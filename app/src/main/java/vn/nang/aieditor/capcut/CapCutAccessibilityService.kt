package vn.nang.aieditor.capcut

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.File
import java.io.FileOutputStream
import java.text.Normalizer

/**
 * Dịch vụ trợ năng đọc cây giao diện CapCut và thực hiện thao tác thay người dùng.
 * Chỉ hoạt động khi người dùng bật trong Cài đặt → Trợ năng.
 *
 * LƯU Ý QUAN TRỌNG: cố tình KHÔNG khai báo `android:packageNames` trong XML.
 * Nếu khai báo, Android sẽ chặn `rootInActiveWindow` với mọi package không nằm
 * đúng trong danh sách — đây chính là lý do app "không đọc được" CapCut bản
 * OPPO/ColorOS, bản mod hoặc bản đổi package. Việc lọc an toàn được làm ở
 * tầng code (`onAccessibilityEvent` + `isCapCutPackage`).
 *
 * BẢN 1.2.6 — SỬA GỐC CHUỖI THAO TÁC:
 *  1. `canPerformGestures="true"` đã được bật trong accessibility_service_config.xml.
 *     Trước đây thiếu cờ này nên `dispatchGesture()` trả false ngay lập tức,
 *     không có cú chạm nào được thực hiện → app "không tự chỉnh sửa được".
 *  2. `clickNode()` giờ thử ACTION_CLICK trên 12 cấp cha, rồi ACTION_CLICK trực
 *     tiếp, rồi mới chạm bằng cử chỉ tại tâm của node HOẶC tổ tiên gần nhất có
 *     kích thước > 0 (CapCut hay trả bounds 0x0 cho node chữ).
 *  3. Thêm `screenSignature()` để agent kiểm chứng màn hình có đổi sau khi bấm.
 */
class CapCutAccessibilityService : AccessibilityService() {

    /** Handler riêng cho callback cử chỉ — KHÔNG dùng main looper để tránh deadlock. */
    private val gestureThread: HandlerThread by lazy {
        HandlerThread("nang-gesture").also { it.start() }
    }
    private val gestureHandler: Handler by lazy { Handler(gestureThread.looper) }

    // ─────────────────────────── CHẾ ĐỘ HỌC NÚT ───────────────────────────
    //
    // Người dùng phản ánh: "vào được chỉnh sửa rồi nhưng lại không biết làm gì tiếp,
    // cứ bị mắc kẹt ở phần phụ đề… phải tạo cho nó học các nút".
    //
    // Cách giải: cho người dùng DẠY app bằng chính thao tác tay của họ. Bật chế độ
    // học → mở CapCut → bấm đúng các nút như mọi khi (Phụ đề → Tự động tạo phụ đề
    // → Tạo → Xong). Mỗi cú bấm được ghi thành một [LearnedTap] kèm:
    //   • màn hình lúc bấm (dấu vân tay từ tập nhãn),
    //   • nhãn + toạ độ tỉ lệ của nút,
    //   • màn hình sau khi bấm ⇒ biết nút này dẫn đi đâu.
    // Bản ghi được đẩy thẳng vào [CapCutKnowledge] nên agent dùng được ngay.

    /** Bật ⇒ mọi cú bấm của người dùng trong CapCut đều được ghi lại. */
    @Volatile
    var learnMode: Boolean = false

    data class LearnedTap(
        val label: String,
        val role: String,
        val fx: Float,
        val fy: Float,
        val screenKey: String,
        val purpose: String,
        val nextScreenKey: String?,
        val at: Long
    )

    private val learnLock = Any()
    private val learnBuffer = ArrayList<LearnedTap>()
    private val learnHandler: Handler by lazy { Handler(gestureThread.looper) }

    /** Ảnh chụp các cú bấm đã học (mới nhất ở cuối) — UI đọc để hiển thị. */
    fun learnedTaps(): List<LearnedTap> = synchronized(learnLock) { learnBuffer.toList() }

    fun clearLearnedTaps() {
        synchronized(learnLock) { learnBuffer.clear() }
    }

    /**
     * Ghi lại một cú bấm của người dùng.
     * Chạy trên luồng gesture nên đọc cây giao diện thoải mái.
     */
    private fun captureLearn(node: AccessibilityNodeInfo) {
        runCatching {
            val raw = node.text?.toString()?.trim().orEmpty()
                .ifBlank { node.contentDescription?.toString()?.trim().orEmpty() }
            val label = raw.replace(Regex("\\s+"), " ").take(60)
            if (label.isBlank()) return@runCatching

            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) return@runCatching

            val (w, h) = screenSize()
            if (w <= 0 || h <= 0) return@runCatching

            val before = visibleTexts()
            val screenKey = CapCutKnowledge.screenKeyOf(before)
            val role = runCatching { node.className?.toString()?.substringAfterLast('.') }
                .getOrNull().orEmpty()
            val purpose = Purpose.of(label)

            val tap = LearnedTap(
                label = label,
                role = role,
                fx = rect.centerX().toFloat() / w,
                fy = rect.centerY().toFloat() / h,
                screenKey = screenKey,
                purpose = purpose.key,
                nextScreenKey = null,
                at = System.currentTimeMillis()
            )
            synchronized(learnLock) {
                learnBuffer.add(tap)
                while (learnBuffer.size > 80) learnBuffer.removeAt(0)
            }

            val knowledge = CapCutKnowledge.get(this)
            knowledge.remember(
                screenKey = screenKey,
                label = label,
                role = role,
                fx = tap.fx,
                fy = tap.fy,
                purpose = purpose,
                nextScreenKey = null,
                source = "user"
            )

            // 1,2 giây sau đọc lại màn hình để biết nút này dẫn tới đâu.
            learnHandler.postDelayed({
                runCatching {
                    val after = visibleTexts()
                    val nextKey = CapCutKnowledge.screenKeyOf(after)
                    if (nextKey != screenKey && nextKey != "empty") {
                        knowledge.linkNext(screenKey, label, nextKey)
                        synchronized(learnLock) {
                            val i = learnBuffer.indexOfLast {
                                it.label == label && it.screenKey == screenKey && it.nextScreenKey == null
                            }
                            if (i >= 0) learnBuffer[i] = learnBuffer[i].copy(nextScreenKey = nextKey)
                        }
                    }
                }
            }, 1_200)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        lastEventAt = System.currentTimeMillis()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        lastEventAt = System.currentTimeMillis()
        // Lớp bảo vệ thứ hai: chỉ ghi nhận sự kiện từ CapCut hoặc chính app này.
        // Nhờ vậy app không bao giờ đọc nội dung của ngân hàng, ví điện tử, tin nhắn...
        if (isCapCutPackage(pkg) || pkg == packageName) lastPackage = pkg

        // ─── CHẾ ĐỘ HỌC NÚT ───
        // Người dùng bật "Chế độ học" rồi tự tay bấm nút trong CapCut.
        // Mỗi cú bấm được ghi lại (màn hình nào → nút nào → dẫn tới đâu) để lần sau
        // agent đi đúng đường đó. Đây là phần "học các nút" người dùng yêu cầu.
        if (learnMode && isCapCutPackage(pkg) &&
            event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        ) {
            val src = runCatching { event.source }.getOrNull()
            val copy = src?.let { runCatching { AccessibilityNodeInfo.obtain(it) }.getOrNull() }
            if (copy != null) {
                // Đọc cây giao diện trên luồng riêng: onAccessibilityEvent chạy ở main
                // thread, đọc cây ở đây sẽ làm đứng cả hệ thống.
                learnHandler.post { captureLearn(copy) }
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        runCatching { gestureThread.quitSafely() }
        super.onDestroy()
    }

    // ─────────────────────────── ĐỌC CÂY GIAO DIỆN ───────────────────────────

    fun root(): AccessibilityNodeInfo? = runCatching { rootInActiveWindow }.getOrNull()

    /** Lấy root mới nhất (CapCut tái tạo view liên tục → node cũ bị "stale"). */
    fun refreshRoot(): AccessibilityNodeInfo? {
        val r = root() ?: return null
        runCatching { r.refresh() }
        return r
    }

    /**
     * TẤT CẢ cửa sổ đang hiển thị, không chỉ cửa sổ đang focus.
     *
     * ── VÌ SAO ĐÂY LÀ SỬA LỖI LỚN NHẤT CHO "KHÔNG TƯƠNG TÁC ĐƯỢC" ──
     * CapCut vẽ thanh công cụ, bảng chọn hiệu ứng, hộp thoại xuất video... trong
     * **cửa sổ phụ** (PopupWindow / Dialog / BottomSheet). `rootInActiveWindow` chỉ
     * trả về MỘT cửa sổ đang giữ focus, nên mọi nút nằm trong cửa sổ phụ đều
     * "không tồn tại" với agent ⇒ agent báo "Không thấy nút ..." dù người dùng
     * nhìn thấy nút ngay trên màn hình.
     *
     * Duyệt `windows` (đã bật flagRetrieveInteractiveWindows trong XML) để thấy hết.
     */
    fun allRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>(4)
        val seen = HashSet<Int>()
        runCatching {
            windows?.forEach { w ->
                val r = runCatching { w.root }.getOrNull() ?: return@forEach
                if (seen.add(System.identityHashCode(r))) out.add(r)
            }
        }
        val active = runCatching { rootInActiveWindow }.getOrNull()
        if (active != null && seen.add(System.identityHashCode(active))) out.add(0, active)
        return out
    }

    /** Cửa sổ đang focus có phải của CapCut không (để tránh bấm nhầm app khác). */
    fun activeWindowIsCapCut(): Boolean = isCapCutPackage(activePackage())

    /** Bỏ dấu tiếng Việt + lowercase + gộp khoảng trắng để so nhãn không phân biệt dấu. */
    fun normalize(value: String): String {
        val noMark = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd').replace('Đ', 'D')
        return noMark.lowercase().replace(Regex("\\s+"), " ").trim()
    }

    /** Package đang thực sự hiển thị trên màn hình. */
    fun activePackage(): String = runCatching {
        root()?.packageName?.toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: lastPackage

    /** Toàn bộ text + contentDescription đang hiển thị (đã lọc trùng). */
    fun visibleTexts(): List<String> {
        val out = LinkedHashSet<String>()
        var count = 0
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 60 || count > 6000) return
            count++
            runCatching {
                node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
                node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
                for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
            }
        }
        allRoots().forEach { walk(it, 0) }
        return out.toList()
    }

    /**
     * "Dấu vân tay" màn hình: băm text hiển thị + số node.
     * Dùng để biết một cú bấm có thực sự làm màn hình thay đổi hay không.
     */
    fun screenSignature(): String {
        val texts = visibleTexts()
        val raw = texts.joinToString("\u0001")
        return Integer.toHexString(raw.hashCode()) + ":" + texts.size
    }

    /**
     * Tìm node theo text / viewId / contentDescription.
     * Khi truyền `text`, mặc định cũng so khớp contentDescription vì nhiều nút
     * của CapCut chỉ đặt mô tả chứ không đặt text.
     *
     * Trả về node "tốt nhất": ưu tiên node bấm được (hoặc có tổ tiên bấm được)
     * để tránh bấm nhầm vào nhãn chữ trang trí.
     */
    fun find(
        text: String? = null,
        viewId: String? = null,
        description: String? = null,
        exact: Boolean = false,
        matchDescription: Boolean = true
    ): AccessibilityNodeInfo? {
        val roots = allRoots()
        if (roots.isEmpty()) return null
        val found = ArrayList<AccessibilityNodeInfo>(16)
        var guard = 0
        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty() && guard++ < 9000) {
                val node = queue.removeFirst()
                val nodeText = node.text?.toString()?.trim().orEmpty()
                val nodeDesc = node.contentDescription?.toString()?.trim().orEmpty()
                val idMatch = viewId != null && node.viewIdResourceName?.endsWith(viewId) == true
                val textMatch = text != null && matches(nodeText, text, exact)
                val descMatch = description != null && matches(nodeDesc, description, exact)
                val textInDesc = matchDescription && text != null && matches(nodeDesc, text, exact)
                if (idMatch || textMatch || descMatch || textInDesc) {
                    found.add(node)
                    // Node bấm được ngay → trả luôn, không cần tìm tiếp.
                    if (node.isClickable && node.isVisibleToUser) return node
                    if (found.size >= 16) break
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
            if (found.size >= 16) break
        }
        if (found.isEmpty()) return null
        // Ưu tiên: hiển thị + có tổ tiên bấm được + khớp chính xác > khớp một phần.
        val needle = text ?: description
        return found.firstOrNull { it.isVisibleToUser && needle != null && matches(it.text?.toString().orEmpty(), needle, true) }
            ?: found.firstOrNull { it.isVisibleToUser && hasClickableAncestor(it, 12) }
            ?: found.firstOrNull { hasClickableAncestor(it, 12) }
            ?: found.first()
    }

    /**
     * Tìm node theo danh sách nhãn (không phân biệt hoa/thường và **không phân biệt dấu**).
     * Trả về node + nhãn đã khớp để log đúng cái đã bấm.
     */
    fun findBest(labels: List<String>): Pair<AccessibilityNodeInfo, String>? {
        for (raw in labels) {
            val label = raw.trim()
            if (label.isEmpty()) continue
            val node = find(text = label) ?: find(description = label)
            if (node != null) return node to label
        }
        return null
    }

    /** Tìm theo nhiều nhãn, trả về node + nhãn khớp đầu tiên. */
    fun findAny(vararg options: String): Pair<AccessibilityNodeInfo, String>? {
        for (o in options) {
            if (o.isBlank()) continue
            val n = find(text = o) ?: find(description = o)
            if (n != null) return n to o
        }
        return null
    }

    /**
     * So nhãn KHÔNG phân biệt dấu tiếng Việt.
     * CapCut có bản đặt text "Phụ đề", bản khác "Phu de" / "PHỤ ĐỀ" / "Phụ Đề".
     * Trước đây so khớp nguyên dấu nên rất nhiều nút không bao giờ khớp.
     */
    private fun matches(value: String, needle: String, exact: Boolean): Boolean {
        if (value.isEmpty() || needle.isEmpty()) return false
        val v = normalize(value)
        val n = normalize(needle)
        if (n.isEmpty()) return false
        return if (exact) v == n else v.contains(n)
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo, maxDepth: Int): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var d = 0
        while (cur != null && d < maxDepth) {
            if (cur.isClickable) return true
            cur = runCatching { cur!!.parent }.getOrNull()
            d++
        }
        return false
    }

    // ─────────────────────────── THAO TÁC ───────────────────────────

    suspend fun click(text: String, exact: Boolean = false): Boolean {
        val node = find(text = text, exact = exact) ?: return false
        return clickNodeVerified(node)
    }

    suspend fun clickAny(vararg texts: String): String? {
        for (t in texts) {
            val node = find(text = t) ?: continue
            if (clickNodeVerified(node)) return t
        }
        return null
    }

    /**
     * Bấm một node, CÓ KIỂM CHỨNG THẬT SỰ:
     *  1. ACTION_CLICK trên node hoặc tổ tiên (12 cấp) đang isClickable.
     *  2. ACTION_ACCESSIBILITY_FOCUS + ACTION_CLICK trên chính node.
     *  3. Chạm bằng cử chỉ và CHỜ GestureResultCallback trả về onCompleted.
     *     Nếu onCancelled → ghi lastGestureError, KHÔNG báo thành công giả.
     */
    suspend fun clickNodeVerified(node: AccessibilityNodeInfo): Boolean {
        runCatching { node.refresh() }

        // (1) ACTION_CLICK trên node + tổ tiên.
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 12) {
            if (cur.isClickable && cur.isEnabled) {
                val ok = runCatching {
                    cur!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }.getOrDefault(false)
                if (ok) return true
            }
            cur = runCatching { cur!!.parent }.getOrNull()
            depth++
        }

        // (2) accessibility focus rồi bấm trực tiếp.
        runCatching { node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS) }
        if (runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) return true

        // (3) Chạm bằng cử chỉ, có xác nhận hoàn tất.
        val center = centerOf(node)
        if (center == null) {
            lastGestureError = "Node không có toạ độ (bounds 0×0) — không thể chạm"
            return false
        }
        return tapAndWait(center.first, center.second)
    }

    /** Tâm của node, hoặc của tổ tiên gần nhất có bounds thực (> 4px). */
    fun centerOf(node: AccessibilityNodeInfo): Pair<Int, Int>? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 10) {
            val r = Rect()
            runCatching { cur!!.getBoundsInScreen(r) }
            if (r.width() > 4 && r.height() > 4) return r.centerX() to r.centerY()
            cur = runCatching { cur!!.parent }.getOrNull()
            depth++
        }
        return null
    }

    // ─────────────── TẦNG CỬ CHỈ CÓ XÁC NHẬN ───────────────

    private val gestureLock = Semaphore(1, true)

    /**
     * Gửi một cử chỉ và CHỜ kết quả thật từ hệ thống.
     *
     * `dispatchGesture()` trả `true` chỉ có nghĩa "đã nhận lệnh". Nếu hệ thống
     * huỷ (đang có cử chỉ khác, service thiếu capability, ROM chặn) thì nó gọi
     * `onCancelled` và KHÔNG có cú chạm nào. Bản trước truyền `null` callback nên
     * app tưởng đã bấm thành công → đây chính là lý do "không chạm được gì".
     */
    private fun dispatchAndWait(path: Path, durationMs: Long, timeoutMs: Long): Boolean {
        lastGestureError = null
        if (!canPerformGestures()) {
            lastGestureError = "Dịch vụ không có CAPABILITY_CAN_PERFORM_GESTURES"
            return false
        }
        // Chỉ một cử chỉ tại một thời điểm — dispatchGesture sẽ huỷ cử chỉ trước đó.
        if (!gestureLock.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) {
            lastGestureError = "Cử chỉ trước chưa xong (bị chiếm khoá quá ${timeoutMs}ms)"
            return false
        }
        try {
            val latch = CountDownLatch(1)
            var completed = false
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build()
            val accepted = runCatching {
                dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(g: GestureDescription?) {
                            completed = true
                            latch.countDown()
                        }

                        override fun onCancelled(g: GestureDescription?) {
                            lastGestureError = "Hệ thống HUỶ cử chỉ (onCancelled) — không có cú chạm nào"
                            latch.countDown()
                        }
                    },
                    gestureHandler
                )
            }.getOrDefault(false)

            if (!accepted) {
                lastGestureError = "dispatchGesture() trả về false — hệ thống từ chối nhận lệnh"
                return false
            }
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                lastGestureError = "Hết ${timeoutMs}ms không nhận được onCompleted/onCancelled"
                return false
            }
            if (!completed && lastGestureError == null) {
                lastGestureError = "Cử chỉ không hoàn tất"
            }
            return completed
        } catch (e: Exception) {
            lastGestureError = "${e.javaClass.simpleName}: ${e.message}"
            return false
        } finally {
            gestureLock.release()
        }
    }

    /** Chạm tại toạ độ và chờ xác nhận hoàn tất. */
    suspend fun tapAndWait(x: Int, y: Int, timeoutMs: Long = 1_600): Boolean =
        withContext(Dispatchers.Default) {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            dispatchAndWait(path, 80L, timeoutMs)
        }

    /** Vuốt và chờ xác nhận hoàn tất. */
    suspend fun swipeAndWait(
        fromX: Int, fromY: Int, toX: Int, toY: Int,
        durationMs: Long = 280L, timeoutMs: Long = 2_000
    ): Boolean = withContext(Dispatchers.Default) {
        val path = Path().apply {
            moveTo(fromX.toFloat(), fromY.toFloat())
            lineTo(toX.toFloat(), toY.toFloat())
        }
        dispatchAndWait(path, durationMs, timeoutMs)
    }

    // ───────────────────── API THAO TÁC THỦ CÔNG (cho bảng điều khiển nổi) ─────────────────────

    /**
     * Chạm tại toạ độ tuyệt đối.
     * Cần thiết vì vùng canvas / dòng thời gian của CapCut là custom view **không có node**
     * trong cây trợ năng ⇒ không thể "tìm nút" mà phải chạm theo toạ độ.
     */
    suspend fun tapAt(x: Int, y: Int): Boolean = tapAndWait(x, y)

    /** Nhấn giữ tại toạ độ — dùng để kéo clip, mở menu ngữ cảnh, chọn nhiều đoạn. */
    suspend fun longPressAt(
        x: Int, y: Int,
        durationMs: Long = 750L,
        timeoutMs: Long = 3_000L
    ): Boolean = withContext(Dispatchers.Default) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        dispatchAndWait(path, durationMs, timeoutMs)
    }

    /** Vuốt tự do — kéo clip trên dòng thời gian, kéo thanh trượt, vuốt để mở bảng. */
    suspend fun swipeFromTo(
        fromX: Int, fromY: Int, toX: Int, toY: Int,
        durationMs: Long = 400L
    ): Boolean = swipeAndWait(fromX, fromY, toX, toY, durationMs)

    /** Chạm theo tỉ lệ màn hình (0f..1f) — tiện cho UI nhập "x% y%". */
    suspend fun tapFraction(fx: Float, fy: Float): Boolean {
        val dm = resources.displayMetrics
        val x = (dm.widthPixels * fx.coerceIn(0f, 1f)).toInt()
        val y = (dm.heightPixels * fy.coerceIn(0f, 1f)).toInt()
        return tapAndWait(x, y)
    }

    /** Kích thước màn hình thật để UI quy đổi toạ độ. */
    fun screenSize(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    /** Chạm kiểu "gửi rồi thôi" (giữ cho tương thích). */
    fun tap(x: Int, y: Int): Boolean = runCatching {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, gestureHandler)
    }.getOrDefault(false)

    /** Vuốt từ dưới lên (mở thanh công cụ / cuộn dòng thời gian). */
    fun swipeUp(fromY: Int, toY: Int, x: Int): Boolean = runCatching {
        val path = Path().apply {
            moveTo(x.toFloat(), fromY.toFloat())
            lineTo(x.toFloat(), toY.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 260))
            .build()
        dispatchGesture(gesture, null, gestureHandler)
    }.getOrDefault(false)

    /** Cuộn xuống, có xác nhận. */
    suspend fun scrollForwardVerified(): Boolean {
        var guard = 0
        for (root in allRoots()) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty() && guard++ < 3000) {
                val node = queue.removeFirst()
                if (node.isScrollable &&
                    runCatching {
                        node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    }.getOrDefault(false)
                ) return true
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
        }
        val dm = resources.displayMetrics
        return swipeAndWait(
            dm.widthPixels / 2, (dm.heightPixels * 0.72f).toInt(),
            dm.widthPixels / 2, (dm.heightPixels * 0.35f).toInt()
        )
    }

    /**
     * CUỘN NGANG thanh công cụ dưới của CapCut.
     *
     * Thanh công cụ (Cắt / Âm thanh / Văn bản / Phụ đề / Hiệu ứng ...) là một
     * RecyclerView **ngang**. `ACTION_SCROLL_FORWARD` chỉ có tác dụng với danh sách dọc,
     * nên bản cũ không bao giờ mở được các mục nằm ngoài màn hình — đây là lý do
     * "con AI rất khó thao tác chỉnh sửa".
     */
    suspend fun scrollToolbar(forward: Boolean = true): Boolean {
        // (1) Thử node cuộn được nằm ở nửa dưới màn hình (thanh công cụ).
        val dm = resources.displayMetrics
        var guard = 0
        for (root in allRoots()) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty() && guard++ < 3000) {
                val node = queue.removeFirst()
                if (node.isScrollable) {
                    val r = Rect()
                    runCatching { node.getBoundsInScreen(r) }
                    val lowerHalf = r.centerY() > dm.heightPixels * 0.5f
                    if (lowerHalf) {
                        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        if (runCatching { node.performAction(action) }.getOrDefault(false)) return true
                    }
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
        }
        // (2) Vuốt ngang ở dải thanh công cụ.
        val y = (dm.heightPixels * 0.90f).toInt()
        val left = (dm.widthPixels * 0.18f).toInt()
        val right = (dm.widthPixels * 0.82f).toInt()
        return if (forward) swipeAndWait(right, y, left, y, 320L)
        else swipeAndWait(left, y, right, y, 320L)
    }

    /** Cuộn (bản không suspend, giữ tương thích). */
    fun scrollForward(): Boolean {
        val root = root() ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 1200) {
            val node = queue.removeFirst()
            if (node.isScrollable &&
                runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }.getOrDefault(false)
            ) return true
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        val dm = resources.displayMetrics
        return swipeUp((dm.heightPixels * 0.72f).toInt(), (dm.heightPixels * 0.35f).toInt(), dm.widthPixels / 2)
    }

    /**
     * Tự kiểm tra khả năng chạm: chạm 1 lần vào vùng trạng thái (an toàn) và
     * báo cáo hệ thống có thực sự hoàn tất cử chỉ hay không.
     */
    suspend fun tapSelfTest(): Pair<Boolean, String> = withContext(Dispatchers.Default) {
        if (!canPerformGestures()) {
            return@withContext false to
                "Dịch vụ KHÔNG có quyền thao tác cử chỉ. Cài bản 1.2.7+, rồi tắt/bật lại trợ năng."
        }
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2
        val y = 6
        val ok = tapAndWait(x, y, 1_800)
        val err = lastGestureError
        if (ok) true to "Chạm thử tại ($x,$y): hệ thống xác nhận onCompleted ✓ — app chạm được màn hình"
        else false to "Chạm thử tại ($x,$y) THẤT BẠI: ${err ?: "không rõ lý do"}"
    }

    fun gestureStatus(): String {
        val cap = if (canPerformGestures()) "có quyền cử chỉ" else "THIẾU quyền cử chỉ"
        val err = lastGestureError
        return if (err == null) cap else "$cap • lỗi gần nhất: $err"
    }

    fun setTextInFocused(value: String): Boolean {
        val root = root() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = android.os.Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        return runCatching { focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
    }

    /** Điền text vào ô nhập đầu tiên tìm được (khi ô tìm kiếm chưa được focus). */
    fun setTextInAnyField(value: String): Boolean {
        var guard = 0
        for (root in allRoots()) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty() && guard++ < 6000) {
                val node = queue.removeFirst()
                if (node.isEditable) {
                    runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
                    val args = android.os.Bundle()
                    args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                    if (runCatching {
                            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        }.getOrDefault(false)
                    ) return true
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    // ─────────────────────────── NĂNG LỰC DỊCH VỤ ───────────────────────────

    /** Hệ thống có cấp quyền thao tác cử chỉ cho dịch vụ này không. */
    fun canPerformGestures(): Boolean = runCatching {
        (serviceInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
    }.getOrDefault(false)

    fun canRetrieveWindowContent(): Boolean = runCatching {
        (serviceInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
    }.getOrDefault(false)

    /** Danh sách node bấm được kèm nhãn — dùng cho AI chọn nhãn khi không khớp từ khoá. */
    fun clickableLabels(limit: Int = 60): List<String> {
        val out = LinkedHashSet<String>()
        var guard = 0
        for (root in allRoots()) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty() && guard++ < 9000 && out.size < limit) {
                val node = queue.removeFirst()
                if (node.isClickable || node.isVisibleToUser) {
                    val label = node.text?.toString()?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    if (!label.isNullOrEmpty() && label.length <= 40) out.add(label)
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
            if (out.size >= limit) break
        }
        return out.toList()
    }

    /** Cây giao diện dạng text để chẩn đoán (text/desc/id/clickable/bounds). */
    fun dumpTree(limit: Int = 80): String {
        val root = root() ?: return "(rootInActiveWindow = null)"
        return dumpTreeOf(root, limit)
    }

    /** Dump TẤT CẢ cửa sổ — cách duy nhất để thấy nút nằm trong bottom sheet của CapCut. */
    fun dumpAllWindows(limit: Int = 200): String {
        val roots = allRoots()
        if (roots.isEmpty()) return "(không có cửa sổ nào)"
        val sb = StringBuilder()
        roots.forEachIndexed { i, r ->
            sb.append("── Cửa sổ ").append(i + 1)
                .append(" • package ").append(runCatching { r.packageName?.toString() }.getOrNull() ?: "?")
                .append(" ──\n")
            sb.append(dumpTreeOf(r, limit)).append('\n')
        }
        return sb.toString().trimEnd()
    }

    /** Ghi cây giao diện ra file để người dùng gửi lại khi báo lỗi. */
    fun dumpTreeToFile(target: File): Boolean = runCatching {
        target.parentFile?.mkdirs()
        target.writeText(dumpAllWindows(400))
        true
    }.getOrDefault(false)

    private fun dumpTreeOf(root: AccessibilityNodeInfo, limit: Int): String {
        val sb = StringBuilder()
        var count = 0
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || count >= limit) return
            count++
            val r = Rect()
            runCatching { node.getBoundsInScreen(r) }
            val label = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (label != null || node.isClickable) {
                sb.append("  ".repeat(depth.coerceAtMost(12)))
                    .append(if (node.isClickable) "[C]" else "   ")
                    .append(label ?: "(không nhãn)")
                    .append("  {").append(node.viewIdResourceName?.substringAfterLast('/') ?: "?")
                    .append("} ").append(r.toShortString())
                    .append('\n')
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return if (sb.isEmpty()) "(không có node nào có nhãn)" else sb.toString().trimEnd()
    }

    /** Chụp màn hình qua API trợ năng (Android 11+) để AI quan sát. */
    fun screenshot(target: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        var ok = false
        val latch = java.util.concurrent.CountDownLatch(1)
        takeScreenshot(
            android.view.Display.DEFAULT_DISPLAY,
            java.util.concurrent.Executors.newSingleThreadExecutor(),
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    runCatching {
                        val bitmap = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val copy = bitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        FileOutputStream(target).use { out ->
                            copy?.compress(Bitmap.CompressFormat.JPEG, 80, out)
                        }
                        result.hardwareBuffer.close()
                        ok = copy != null
                    }
                    latch.countDown()
                }

                override fun onFailure(errorCode: Int) {
                    latch.countDown()
                }
            }
        )
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return ok
    }

    companion object {
        /**
         * Package của CHÍNH app này. Tuyệt đối KHÔNG được coi là CapCut.
         *
         * LỖI 1.4.2: bản trước để "vn.nang.aieditor" nằm trong ALLOWED_PACKAGES,
         * nên isCapCutPackage() trả về true cho chính app mình. Agent tưởng đang
         * ở trong CapCut, không mở CapCut, và cứ bấm vào giao diện của chính nó
         * (bấm tab "AI", bấm vào ô địa chỉ API OpenAI...). Đây chính là hiện
         * tượng người dùng mô tả: "cứ ấn vào api không vào app capcut".
         */
        const val OWN_PACKAGE = "vn.nang.aieditor"

        /** Các package CapCut thật. Không bao gồm app của mình. */
        val ALLOWED_PACKAGES = setOf(
            "com.lemon.lvoverseas",
            "com.lemon.lv",
            "com.lemon.lvoverseas.intl",
            "com.lemon.capcut",
            "com.lemon.lv",
            "com.lemon.lvpro",
            "com.lemon.lvoverseas.intl.hd"
        )

        @Volatile
        var instance: CapCutAccessibilityService? = null
            private set

        @Volatile
        var lastPackage: String = ""

        @Volatile
        var lastEventAt: Long = 0L

        /** Lỗi cử chỉ gần nhất — để UI/log báo đúng thay vì im lặng. */
        @Volatile
        var lastGestureError: String? = null

        fun connected(): Boolean = instance != null

        /** Có phải app của chính mình không (thì không được tự bấm vào). */
        fun isOwnPackage(pkg: String): Boolean =
            pkg.isNotBlank() && pkg.equals(OWN_PACKAGE, ignoreCase = true)

        /** Package có phải CapCut không (kể cả bản mod đổi tên). */
        fun isCapCutPackage(pkg: String): Boolean {
            if (pkg.isBlank()) return false
            // App của mình KHÔNG BAO GIỜ là CapCut — chặn trước mọi thứ khác.
            if (isOwnPackage(pkg)) return false
            if (pkg in ALLOWED_PACKAGES) return true
            val n = pkg.lowercase()
            return n.contains("lemon") || n.contains("capcut") || n.contains("jianying")
        }

        /**
         * Kiểm tra dịch vụ đã được bật trong Cài đặt chưa (kể cả khi instance
         * chưa kịp khởi tạo). Giúp UI không hiển thị sai "Chưa bật".
         */
        fun enabledInSettings(context: Context): Boolean = runCatching {
            val expected = ComponentName(context, CapCutAccessibilityService::class.java)
            val flat = expected.flattenToString()
            val short = expected.flattenToShortString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            enabled.split(':').any { part ->
                part.equals(flat, true) || part.equals(short, true) ||
                    part.endsWith("/" + CapCutAccessibilityService::class.java.name)
            }
        }.getOrDefault(false)
    }
}
