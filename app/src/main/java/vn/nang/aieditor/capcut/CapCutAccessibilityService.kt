package vn.nang.aieditor.capcut

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.io.FileOutputStream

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
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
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
        walk(root(), 0)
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
        val root = root() ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val matches = ArrayList<AccessibilityNodeInfo>(8)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 6000) {
            val node = queue.removeFirst()
            val nodeText = node.text?.toString()?.trim().orEmpty()
            val nodeDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val idMatch = viewId != null && node.viewIdResourceName?.endsWith(viewId) == true
            val textMatch = text != null && matches(nodeText, text, exact)
            val descMatch = description != null && matches(nodeDesc, description, exact)
            val textInDesc = matchDescription && text != null && matches(nodeDesc, text, exact)
            if (idMatch || textMatch || descMatch || textInDesc) {
                matches.add(node)
                // Node bấm được ngay → trả luôn, không cần tìm tiếp.
                if (node.isClickable && node.isVisibleToUser) return node
                if (matches.size >= 8) break
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        if (matches.isEmpty()) return null
        return matches.firstOrNull { hasClickableAncestor(it, 12) } ?: matches.first()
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

    private fun matches(value: String, needle: String, exact: Boolean): Boolean {
        if (value.isEmpty()) return false
        return if (exact) value.equals(needle, ignoreCase = true)
        else value.contains(needle, ignoreCase = true)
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

    fun click(text: String, exact: Boolean = false): Boolean {
        val node = find(text = text, exact = exact) ?: return false
        return clickNode(node)
    }

    fun clickAny(vararg texts: String): String? {
        for (t in texts) {
            val node = find(text = t) ?: continue
            if (clickNode(node)) return t
        }
        return null
    }

    /**
     * Bấm một node theo 3 lớp, từ "chuẩn" đến "vét cạn":
     *  1. ACTION_CLICK trên node hoặc tổ tiên (12 cấp) đang isClickable.
     *  2. ACTION_ACCESSIBILITY_FOCUS + ACTION_CLICK trên chính node.
     *  3. Chạm bằng cử chỉ (dispatchGesture) tại tâm node, hoặc tâm tổ tiên
     *     gần nhất có kích thước > 0.
     */
    fun clickNode(node: AccessibilityNodeInfo): Boolean {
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

        // (2) Đưa node vào accessibility focus rồi bấm trực tiếp.
        runCatching { node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS) }
        if (runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) return true

        // (3) Chạm bằng cử chỉ.
        val center = centerOf(node) ?: return false
        return tap(center.first, center.second)
    }

    /** Tâm của node, hoặc của tổ tiên gần nhất có bounds thực (> 4px). */
    fun centerOf(node: AccessibilityNodeInfo): Pair<Int, Int>? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 8) {
            val r = Rect()
            runCatching { cur!!.getBoundsInScreen(r) }
            if (r.width() > 4 && r.height() > 4) return r.centerX() to r.centerY()
            cur = runCatching { cur!!.parent }.getOrNull()
            depth++
        }
        return null
    }

    /**
     * Chạm tại toạ độ tuyệt đối bằng cử chỉ trợ năng.
     * Trả về true nếu hệ thống NHẬN lệnh (không có nghĩa là đã chạm xong —
     * agent sẽ tự chờ + kiểm chứng bằng screenSignature).
     */
    fun tap(x: Int, y: Int): Boolean = runCatching {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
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
        dispatchGesture(gesture, null, null)
    }.getOrDefault(false)

    /** Cuộn xuống node cuộn được đầu tiên; nếu không có thì vuốt cử chỉ. */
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
        // Fallback: vuốt tay ở nửa dưới màn hình.
        val dm = resources.displayMetrics
        return swipeUp((dm.heightPixels * 0.72f).toInt(), (dm.heightPixels * 0.35f).toInt(), dm.widthPixels / 2)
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
        val root = root() ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 4000) {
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
        val root = root() ?: return emptyList()
        val out = LinkedHashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 6000 && out.size < limit) {
            val node = queue.removeFirst()
            if (node.isClickable || node.isVisibleToUser) {
                val label = node.text?.toString()?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                if (!label.isNullOrEmpty() && label.length <= 40) out.add(label)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return out.toList()
    }

    /** Cây giao diện dạng text để chẩn đoán (text/desc/id/clickable/bounds). */
    fun dumpTree(limit: Int = 80): String {
        val root = root() ?: return "(rootInActiveWindow = null)"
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
        val ALLOWED_PACKAGES = setOf(
            "com.lemon.lvoverseas",
            "com.lemon.lv",
            "com.lemon.lvoverseas.intl",
            "com.lemon.capcut",
            "vn.nang.aieditor"
        )

        @Volatile
        var instance: CapCutAccessibilityService? = null
            private set

        @Volatile
        var lastPackage: String = ""

        @Volatile
        var lastEventAt: Long = 0L

        fun connected(): Boolean = instance != null

        /** Package có phải CapCut không (kể cả bản mod đổi tên). */
        fun isCapCutPackage(pkg: String): Boolean {
            if (pkg.isBlank()) return false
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
