package vn.nang.aieditor.capcut

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import vn.nang.aieditor.ai.AiMessage
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Capabilities
import vn.nang.aieditor.core.MediaExporter
import vn.nang.aieditor.editor.EditPlan
import java.io.File

/**
 * Điều khiển CapCut theo kịch bản: mở app, nhập media qua share intent,
 * chọn template, bật phụ đề tự động, xuất video.
 *
 * Mọi bước được phát ra ngay qua callback `onStep` để UI hiển thị tiến trình
 * theo thời gian thực.
 *
 * BẢN 1.2.6 — SỬA GỐC "KHÔNG TỰ CHỈNH SỬA ĐƯỢC":
 *  • Trước đây `runPlan` gặp bước lỗi đầu tiên là `return results` → cả kịch
 *    bản dừng, người dùng chỉ thấy "Không tìm thấy nút..." và không có gì xảy ra.
 *    Nay mỗi bước được thử: từ khoá mở rộng → AI chọn nhãn từ chính text đang
 *    hiển thị → ghi log rồi ĐI TIẾP, không dừng cả kịch bản.
 *  • Trước đây bấm xong không biết có ăn. Nay `clickVerified()` so sánh
 *    `screenSignature()` trước/sau, nếu không đổi thì chạm lại bằng cử chỉ.
 *  • Trước đây danh sách nhãn cố định vài từ. Nay có bộ nhãn Việt/Anh rộng
 *    theo từng nhóm chức năng + fallback AI.
 *  • Thêm `ensureImported()` (Thêm → ✓/Nhập/Tiếp theo) và `ensureEditor()`
 *    để không bấm mù trên màn hình chưa vào được dự án.
 */
class CapCutAgent(
    private val context: Context,
    private val router: AiRouter? = null
) {

    // ───────────────────── ĐIỀU KHIỂN TỪ BẢNG NỔI / UI ─────────────────────
    //
    // Người dùng phản ánh: "bấm Chạy trên CapCut rồi rất khó thao tác". Nguyên nhân là
    // kịch bản chạy một mạch 7-15 bước, người dùng không kịp can thiệp khi CapCut
    // hiện một màn hình khác dự kiến. Chế độ TỪNG BƯỚC dừng lại sau mỗi hành động và
    // chờ người dùng bấm "Bước tiếp" ngay trên bảng nổi (khi CapCut đang mở).

    /** Bật ⇒ dừng sau mỗi bước, chờ người dùng xác nhận. */
    @Volatile
    var stepByStep: Boolean = false

    @Volatile
    private var cancelled: Boolean = false

    @Volatile
    private var gate: CompletableDeferred<Unit>? = null

    /** Người dùng bấm "Bước tiếp". */
    fun continueNow() {
        gate?.complete(Unit)
    }

    /** Người dùng bấm "Dừng". */
    fun cancelRun() {
        cancelled = true
        gate?.complete(Unit)
    }

    val isWaiting: Boolean get() = gate != null

    private suspend fun gateWait(label: String, onStep: (StepResult) -> Unit) {
        if (!stepByStep) return
        val d = CompletableDeferred<Unit>()
        gate = d
        onStep(
            StepResult(
                "Chờ bạn xác nhận", true,
                "Đang dừng ở: $label. Bấm \"Bước tiếp\" trên bảng nổi (hoặc trong app) để đi tiếp.",
                progress = true
            )
        )
        d.await()
        gate = null
    }

    data class StepResult(
        val step: String,
        val ok: Boolean,
        val detail: String,
        /** true = đang chạy, chưa phải kết quả cuối (UI hiển thị dấu …) */
        val progress: Boolean = false
    )

    fun serviceConnected(): Boolean = CapCutAccessibilityService.connected()

    fun serviceEnabled(): Boolean = CapCutAccessibilityService.enabledInSettings(context)

    /** Dịch vụ có quyền thao tác cử chỉ chưa (điều kiện để chạm được CapCut). */
    fun gestureCapable(): Boolean =
        CapCutAccessibilityService.instance?.canPerformGestures() ?: false

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun isCapCutInstalled(pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /** Intent mở app: ưu tiên launcher intent, nếu không có thì tự tìm activity LAUNCHER. */
    private fun launchIntentFor(pkg: String): Intent? {
        val pm = context.packageManager
        pm.getLaunchIntentForPackage(pkg)?.let { return it }
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val best = pm.queryIntentActivities(probe, 0).firstOrNull() ?: return null
        return Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(best.activityInfo.packageName, best.activityInfo.name)
    }

    /**
     * Mở CapCut. KHÔNG dùng intent ngầm: nếu package không mở được thì trả false
     * để agent báo lỗi, tuyệt đối không để hệ thống (ColorOS/App Market) chặn
     * intent rồi hiện màn hình "tải app".
     */
    fun openCapCut(pkg: String): Boolean {
        val launch = launchIntentFor(pkg) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching { context.startActivity(launch); true }.getOrDefault(false)
    }

    /** Danh sách package CapCut đã biết (quốc tế, Trung Quốc, bản mod phổ biến). */
    private val capCutCandidates = listOf(
        "com.lemon.lvoverseas",
        "com.lemon.lv",
        "com.lemon.lvoverseas.intl",
        "com.lemon.capcut",
        "com.lemon.lv"
    )

    private fun looksLikeCapCut(pkg: String, label: String): Boolean {
        if (CapCutAccessibilityService.isCapCutPackage(pkg)) return true
        val l = label.lowercase()
        return l.contains("capcut") || l.contains("jianying") || l.contains("剪映") || l.contains("lemon")
    }

    /**
     * Dò CapCut thực tế đang cài trên máy, kể cả bản OPPO/ColorOS hoặc bản mod
     * đổi package. Khớp cả theo tên hiển thị (label) chứ không chỉ package.
     */
    fun installedCapCutPackages(): List<String> {
        val found = LinkedHashSet<String>()
        capCutCandidates.filter { isCapCutInstalled(it) }.forEach { found.add(it) }
        val pm = context.packageManager
        runCatching {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcher, 0).forEach { ri ->
                val p = ri.activityInfo.packageName
                if (p == context.packageName) return@forEach
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault("")
                if (looksLikeCapCut(p, label)) found.add(p)
            }
        }
        runCatching {
            listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE).forEach { action ->
                pm.queryIntentActivities(Intent(action).setType("video/*"), 0).forEach { ri ->
                    val p = ri.activityInfo.packageName
                    if (p == context.packageName) return@forEach
                    val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault("")
                    if (looksLikeCapCut(p, label)) found.add(p)
                }
            }
        }
        return found.toList()
    }

    fun detectCapCutPackage(preferred: String = ""): String? {
        if (preferred.isNotBlank() && isCapCutInstalled(preferred)) return preferred
        return installedCapCutPackages().firstOrNull()
    }

    data class ShareOutcome(
        val ok: Boolean,
        val reason: String,
        val uris: List<Uri> = emptyList(),
        val durationReport: String = ""
    )

    /**
     * Đưa video vào CapCut.
     *
     * ── BẢN 1.3.0: SỬA GỐC LỖI "CHỈ NHẬP ĐƯỢC 3 GIÂY" ──
     *
     * Bản 1.2.7 chia sẻ URI của **FileProvider**. FileProvider phục vụ file bằng chính
     * tiến trình NANG AI. Lúc CapCut đọc file thì tiến trình này đang chạy dịch vụ trợ
     * năng + gọi AI, và quyền đọc URI do intent cấp có thể bị thu hồi khi activity nhận
     * kết thúc ⇒ CapCut đọc dở file rồi dừng ⇒ dòng thời gian chỉ có ~3 giây đầu.
     * Ngoài ra MIME bị ép cứng `video/mp4` nên video .mov/.mkv/.3gp bị dò sai container.
     *
     * Nay:
     *  1. Xuất video ra **MediaStore** (Movies/NANG AI EDITOR) — URI do tiến trình hệ
     *     thống phục vụ, không phụ thuộc app này, tồn tại lâu dài.
     *  2. MIME lấy theo file thật.
     *  3. **Kiểm chứng** byte + thời lượng của bản xuất so với bản gốc.
     *  4. Chỉ khi MediaStore hỏng hoàn toàn mới quay về FileProvider.
     */
    fun shareMediaToCapCut(paths: List<String>, pkg: String): ShareOutcome {
        if (paths.isEmpty()) return ShareOutcome(false, "Không có video nào để nhập")

        val files = paths.map { File(it) }.filter { it.exists() && it.length() > 0L }
        if (files.isEmpty()) return ShareOutcome(false, "File video đã bị xoá hoặc rỗng (0 byte)")

        // (1) Xuất ra MediaStore + kiểm chứng.
        val exported = ArrayList<MediaExporter.Exported>()
        val problems = ArrayList<String>()
        files.forEach { f ->
            MediaExporter.export(context, f)
                .onSuccess { e ->
                    exported.add(e)
                    if (!e.durationOk) {
                        problems.add(
                            "${f.name}: bản xuất ${e.durationMs / 1000.0}s ≠ gốc ${e.sourceDurationMs / 1000.0}s"
                        )
                    }
                }
                .onFailure { problems.add("${f.name}: ${it.message}") }
        }

        val uris = ArrayList<Uri>()
        if (exported.isNotEmpty()) {
            uris.addAll(exported.map { it.uri })
        } else {
            // Dự phòng: FileProvider (chỉ khi MediaStore hỏng hoàn toàn).
            val authority = "${context.packageName}.files"
            files.forEach { f ->
                runCatching { uris.add(FileProvider.getUriForFile(context, authority, f)) }
            }
            if (uris.isEmpty()) {
                return ShareOutcome(
                    false,
                    "Không tạo được URI cho video. " + problems.joinToString("; ")
                )
            }
        }

        // (2) MIME thật; nếu nhiều loại thì dùng video/*.
        val mimes = exported.map { it.mime }.distinct().ifEmpty { listOf(MediaExporter.mimeOf(files.first())) }
        val primaryMime = if (mimes.size == 1) mimes.first() else "video/*"
        val candidateMimes = listOf(primaryMime, "video/*").distinct()

        val pm = context.packageManager
        var chosenMime: String? = null
        var intent: Intent? = null
        for (mime in candidateMimes) {
            val candidate = buildShareIntent(uris, mime)
            val targeted = Intent(candidate).setPackage(pkg)
            if (runCatching { pm.resolveActivity(targeted, 0) }.getOrNull() != null) {
                chosenMime = mime
                intent = candidate
                break
            }
        }
        if (intent == null || chosenMime == null) {
            return ShareOutcome(
                false,
                "$pkg không nhận chia sẻ video ($primaryMime). Sẽ mở CapCut trực tiếp thay vì chia sẻ."
            )
        }

        // (3) Cấp quyền tường minh — một số ROM (ColorOS) chặn grant qua intent.
        runCatching {
            uris.forEach { uri ->
                context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val ok = runCatching { context.startActivity(Intent(intent).setPackage(pkg)); true }
            .getOrDefault(false)

        val durationReport = exported.joinToString(", ") { e ->
            "${e.name} ${"%.1f".format(e.durationMs / 1000.0)}s/${"%.1f".format(e.sourceDurationMs / 1000.0)}s"
        }

        return if (ok) {
            ShareOutcome(
                true,
                "${uris.size} video → $pkg ($chosenMime)" +
                    if (durationReport.isNotBlank()) " • $durationReport" else "" +
                    if (problems.isNotEmpty()) " • ⚠ " + problems.joinToString("; ") else "",
                uris = uris,
                durationReport = durationReport
            )
        } else {
            ShareOutcome(false, "Không mở được trình nhận chia sẻ của $pkg")
        }
    }

    /** Intent chia sẻ đúng chuẩn Android 11+: EXTRA_STREAM + ClipData + grant flags. */
    private fun buildShareIntent(uris: List<Uri>, mime: String): Intent {
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }
        intent.clipData = ClipData.newRawUri("video", uris[0]).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK
        )
        return intent
    }

    /** Chẩn đoán: liệt kê mọi app giống CapCut trên máy + khả năng mở/chia sẻ. */
    fun diagnose(): String {
        val pm = context.packageManager
        val pkgs = installedCapCutPackages()
        val gestureLine = CapCutAccessibilityService.instance?.let {
            "Quyền thao tác cử chỉ: ${if (it.canPerformGestures()) "CÓ ✓" else "KHÔNG ✗ (cần bật canPerformGestures)"}"
        } ?: "Dịch vụ trợ năng: chưa kết nối"
        if (pkgs.isEmpty()) {
            return "Không thấy app nào giống CapCut. Đã dò: ${capCutCandidates.joinToString(", ")} " +
                "+ quét launcher + quét app nhận video/mp4.\n$gestureLine"
        }
        val sb = StringBuilder()
        pkgs.forEach { p ->
            val label = appLabel(p)
            val canLaunch = launchIntentFor(p) != null
            val canShare = runCatching {
                pm.resolveActivity(
                    Intent(Intent.ACTION_SEND).setType("video/mp4").setPackage(p), 0
                ) != null
            }.getOrDefault(false)
            sb.append("• $label ($p) — mở: ${if (canLaunch) "được" else "KHÔNG"}, " +
                "nhận video: ${if (canShare) "có" else "không"}\n")
        }
        sb.append(gestureLine)
        return sb.toString().trimEnd()
    }

    suspend fun waitForText(text: String, timeoutMs: Long = 12_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (CapCutAccessibilityService.instance?.find(text = text) != null) return true
            delay(400)
        }
        return false
    }

    /** Chờ CapCut thực sự lên foreground trước khi bấm, tránh bấm vào màn hình khác. */
    private suspend fun waitForCapCut(pkg: String, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val service = CapCutAccessibilityService.instance
            val active = service?.activePackage().orEmpty()
            if (active == pkg || (active.isNotEmpty() && CapCutAccessibilityService.isCapCutPackage(active))) return true
            if (CapCutAccessibilityService.lastPackage == pkg) return true
            delay(400)
        }
        return false
    }

    // ─────────────────────────── KHO NÚT + KỸ NĂNG ───────────────────────────

    /**
     * Kho nút CapCut: phần dựng sẵn ([Purpose]) + phần người dùng dạy qua "Chế độ học".
     */
    private val knowledge: CapCutKnowledge by lazy { CapCutKnowledge.get(context) }

    fun knowledgeSize(): Int = knowledge.size

    fun knowledgeSummary(): String = knowledge.summary()

    fun knowledgeJson(): String = knowledge.exportJson()

    fun importKnowledge(raw: String): Int = knowledge.importJson(raw)

    fun clearKnowledge() {
        knowledge.clear()
        CapCutAccessibilityService.instance?.clearLearnedTaps()
    }

    /** Các cú bấm người dùng vừa dạy (để UI hiển thị "đã học gì"). */
    fun learnedTaps(): List<CapCutAccessibilityService.LearnedTap> =
        CapCutAccessibilityService.instance?.learnedTaps().orEmpty()

    fun setLearnMode(on: Boolean): Boolean {
        val svc = CapCutAccessibilityService.instance ?: return false
        svc.learnMode = on
        return true
    }

    fun isLearnMode(): Boolean = CapCutAccessibilityService.instance?.learnMode ?: false

    /**
     * ĐẠT MỤC ĐÍCH — thay cho "bấm một nút rồi đi tiếp".
     *
     * Vòng lặp: đọc nhãn đang hiện → hỏi kho nút + từ điển xem nút nào đạt [purpose]
     * → bấm có kiểm chứng → nếu chưa đổi thì cuộn thanh công cụ rồi thử lại.
     * Chỉ dừng khi màn hình thật sự đổi (tức là nút có tác dụng) hoặc hết giờ.
     */
    private suspend fun achieve(
        purpose: Purpose,
        extraLabels: List<String> = emptyList(),
        timeoutMs: Long = 10_000,
        scrollToFind: Boolean = true,
        onProgress: ((String) -> Unit)? = null
    ): StepResult {
        val service = CapCutAccessibilityService.instance
            ?: return StepResult(purpose.title, false, "Chưa bật dịch vụ trợ năng")
        if (purpose == Purpose.OTHER && extraLabels.isEmpty()) {
            return StepResult(purpose.title, false, "Không rõ cần bấm nút nào")
        }

        val end = System.currentTimeMillis() + timeoutMs
        var attempt = 0
        var last: StepResult? = null

        while (System.currentTimeMillis() < end) {
            if (cancelled) return StepResult(purpose.title, false, "Đã dừng theo yêu cầu")

            val visible = service.visibleTexts()
            val beforeKey = CapCutKnowledge.screenKeyOf(visible)
            val learned = knowledge.labelsFor(purpose, visible)
            val dict = if (purpose == Purpose.OTHER) emptyList()
            else visible.filter { Purpose.of(it) == purpose }
            val candidates = (learned + extraLabels + dict + purpose.hintLabels())
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            onProgress?.invoke(
                "Mục đích: ${purpose.title} • thấy ${visible.size} nhãn • sẽ thử: " +
                    candidates.take(4).joinToString(" / ")
            )

            var hitLabel: String? = null
            var hx = 0
            var hy = 0
            val slice = minOf(4_000L, maxOf(1_000L, end - System.currentTimeMillis()))
            val r = clickVerified(
                candidates,
                timeoutMs = slice,
                requireChange = true,
                onHit = { l, x, y -> hitLabel = l; hx = x; hy = y }
            )
            last = r

            if (r.ok) {
                val (w, h) = service.screenSize()
                val label = hitLabel
                if (label != null && w > 0 && h > 0) {
                    val nextKey = CapCutKnowledge.screenKeyOf(service.visibleTexts())
                    knowledge.remember(
                        screenKey = beforeKey,
                        label = label,
                        role = "",
                        fx = hx.toFloat() / w,
                        fy = hy.toFloat() / h,
                        purpose = purpose,
                        nextScreenKey = nextKey,
                        source = "agent"
                    )
                }
                return r
            }

            attempt++
            if (scrollToFind && attempt % 2 == 0) service.scrollToolbar(true)
            delay(300)
        }

        return last ?: StepResult(
            purpose.title, false,
            "Không thấy nút cho \"${purpose.title}\". Đang có: " + screenSnapshot(12)
        )
    }

    /**
     * Chờ tới khi một trong [labels] xuất hiện trên màn hình.
     *
     * [minWaitMs] để không bấm nhầm nút "Xong" còn sót của panel trước — đây là
     * cái bẫy khiến bước phụ đề "bấm xong mà chưa chạy gì".
     */
    private suspend fun waitForAnyLabel(
        labels: List<String>,
        timeoutMs: Long,
        minWaitMs: Long = 0,
        onTick: ((String) -> Unit)? = null
    ): Boolean {
        val service = CapCutAccessibilityService.instance ?: return false
        val start = System.currentTimeMillis()
        val end = start + timeoutMs
        val wanted = labels.map { capcutNorm(it) }.filter { it.isNotEmpty() }
        var lastPct = ""
        while (System.currentTimeMillis() < end) {
            val visible = service.visibleTexts()
            val elapsed = System.currentTimeMillis() - start
            if (elapsed >= minWaitMs) {
                val found = visible.any { v ->
                    val n = capcutNorm(v)
                    n.isNotEmpty() && wanted.any { w -> n == w || n.contains(w) || w.contains(n) }
                }
                if (found) return true
            }
            // Báo tiến trình để người dùng biết CapCut vẫn đang chạy chứ không treo.
            val pct = visible.firstOrNull { Regex("\\d{1,3}\\s?%").containsMatchIn(it) }
            if (pct != null && pct != lastPct) {
                lastPct = pct
                onTick?.invoke("CapCut đang xử lý: $pct — vẫn chờ…")
            } else if (elapsed > 4_000 && lastPct.isEmpty() && elapsed % 6_000 < 800) {
                onTick?.invoke("Vẫn đang chờ CapCut (${elapsed / 1000}s)…")
            }
            delay(700)
        }
        return false
    }

    /**
     * Chạy một kỹ năng nhiều bước. Trả về (số bước đạt, số bước hỏng).
     */
    private suspend fun runSkill(
        skill: CapCutSkill,
        onStep: (StepResult) -> Unit
    ): Pair<Int, Int> {
        var okCount = 0
        var failCount = 0
        onStep(
            StepResult(
                "Kỹ năng: ${skill.title}", true,
                "${skill.steps.size} bước — ${skill.goal}", progress = true
            )
        )

        for ((i, st) in skill.steps.withIndex()) {
            if (cancelled) break
            val tag = "${skill.title} ${i + 1}/${skill.steps.size}"

            // 1) Chờ màn hình chuyển sang trạng thái mong đợi của bước này.
            if (st.waitForLabels.isNotEmpty()) {
                onStep(
                    StepResult(
                        tag, true,
                        "Chờ màn hình hiện: " + st.waitForLabels.take(3).joinToString(" / "),
                        progress = true
                    )
                )
                waitForAnyLabel(st.waitForLabels, minOf(st.timeoutMs, 8_000))
            }

            // 2) Bước cần chờ lâu (nhận dạng giọng nói / xuất video).
            if (st.longWaitMs > 0) {
                onStep(
                    StepResult(
                        tag, true,
                        "${st.title} — chờ tối đa ${st.longWaitMs / 1000}s cho CapCut xử lý…",
                        progress = true
                    )
                )
                val appeared = waitForAnyLabel(
                    st.labels, st.longWaitMs, st.minWaitMs
                ) { msg -> onStep(StepResult(tag, true, msg, progress = true)) }
                if (!appeared) {
                    if (st.optional) {
                        onStep(
                            StepResult(
                                tag, true,
                                "Bỏ qua: hết ${st.longWaitMs / 1000}s chưa thấy nút " +
                                    st.labels.take(2).joinToString("/") +
                                    ". CapCut có thể vẫn đang nhận dạng — chờ thêm hoặc bấm tay."
                            )
                        )
                    } else {
                        failCount++
                        onStep(
                            StepResult(
                                tag, false,
                                "Hết ${st.longWaitMs / 1000}s chưa thấy nút " +
                                    st.labels.take(2).joinToString("/") + ". Đang có: " + screenSnapshot(10)
                            )
                        )
                    }
                    continue
                }
            }

            // 3) Bấm để đạt mục đích.
            val r = achieve(st.purpose, st.labels, st.timeoutMs, st.scrollToFind) { msg ->
                onStep(StepResult(tag, true, msg, progress = true))
            }
            when {
                r.ok -> {
                    okCount++
                    onStep(StepResult(tag, true, r.detail))
                }
                st.optional -> onStep(
                    StepResult(tag, true, "Bỏ qua (không bắt buộc): ${r.detail}")
                )
                else -> {
                    failCount++
                    onStep(StepResult(tag, false, r.detail))
                }
            }
            if (st.settleMs > 0) delay(st.settleMs)
        }
        return okCount to failCount
    }

    /**
     * UI gọi trực tiếp: chạy một kỹ năng theo id ("auto_captions", "export", …).
     * Dùng khi người dùng bấm "Chạy phụ đề" ngay trong app.
     */
    suspend fun runSkillNow(
        skillId: String,
        onStep: (StepResult) -> Unit = {}
    ): List<StepResult> {
        val results = mutableListOf<StepResult>()
        fun emit(r: StepResult) {
            results.add(r)
            lastStatus = "${r.step} — ${r.detail}"
            onStep(r)
        }

        val skill = CapCutSkills.byId(skillId)
        if (skill == null) {
            emit(StepResult("Kỹ năng", false, "Không có kỹ năng \"$skillId\""))
            return results
        }
        val service = CapCutAccessibilityService.instance
        if (service == null) {
            emit(
                StepResult(
                    "Trợ năng", false,
                    "Chưa bật trợ năng. Cài đặt → Trợ năng → NANG AI EDITOR."
                )
            )
            return results
        }
        val pkg = service.activePackage()
        if (!CapCutAccessibilityService.isCapCutPackage(pkg)) {
            emit(
                StepResult(
                    "Chưa ở CapCut", false,
                    "Đang ở \"${pkg.ifBlank { "?" }}\". Hãy mở CapCut và vào dự án trước, rồi bấm lại."
                )
            )
            return results
        }
        emit(StepResult("Bắt đầu", true, "Kỹ năng \"${skill.title}\" trên $pkg", progress = true))
        cancelled = false
        val (ok, fail) = runSkill(skill, ::emit)
        emit(
            StepResult(
                "Tổng kết", ok > 0 && fail == 0,
                "Đạt $ok/${skill.steps.size} bước" + if (fail > 0) ", $fail bước cần xử lý" else " — xong."
            )
        )
        return results
    }

    // ─────────────────────────── BẤM CÓ KIỂM CHỨNG ───────────────────────────

    /** Lý do thật của lần bấm hỏng gần nhất (lấy từ lớp cử chỉ). */
    @Volatile
    private var lastClickError: String? = null

    /**
     * Bấm nút theo danh sách nhãn, CÓ KIỂM CHỨNG:
     *  1. Tìm node theo text/description.
     *  2. Chụp dấu vân tay màn hình trước khi bấm.
     *  3. Bấm (ACTION_CLICK trên tổ tiên → ACTION_CLICK trực tiếp → chạm cử chỉ).
     *  4. Chờ 650ms, so dấu vân tay. Nếu không đổi và `requireChange`, chạm lại
     *     bằng cử chỉ tại tâm node rồi so lại.
     *  5. Hết thời gian: trả về kết quả kèm ảnh chụp text đang hiển thị.
     */
    private suspend fun clickVerified(
        options: List<String>,
        timeoutMs: Long = 6_000,
        requireChange: Boolean = false,
        onHit: ((label: String, cx: Int, cy: Int) -> Unit)? = null,
        onProgress: ((String) -> Unit)? = null
    ): StepResult {
        val service = CapCutAccessibilityService.instance
            ?: return StepResult(options.firstOrNull() ?: "?", false, "Chưa bật dịch vụ trợ năng")
        val clean = options.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return StepResult("?", false, "Không có nhãn nào để bấm")
        onProgress?.invoke("Đang tìm: " + clean.joinToString(" / "))

        val end = System.currentTimeMillis() + timeoutMs
        var tick = 0
        var foundLabel: String? = null
        var clickedOnce = false

        while (System.currentTimeMillis() < end) {
            if (cancelled) return StepResult(clean.first(), false, "Đã dừng theo yêu cầu")

            // findBest: tìm trên TẤT CẢ cửa sổ và không phân biệt dấu tiếng Việt.
            val best = service.findBest(clean)
            if (best != null) {
                val node = best.first
                val option = best.second
                foundLabel = option
                val before = service.screenSignature()
                val center = service.centerOf(node)
                val clicked = service.clickNodeVerified(node)
                if (!clicked) {
                    lastClickError = CapCutAccessibilityService.lastGestureError
                        ?: "node không nhận thao tác"
                } else {
                    clickedOnce = true
                    lastClickError = null
                    delay(650)
                    val after = service.screenSignature()
                    if (after != before) {
                        if (center != null) onHit?.invoke(option, center.first, center.second)
                        return StepResult(option, true, "Đã bấm \"$option\" ✓ màn hình đã đổi")
                    }
                    if (!requireChange) {
                        if (center != null) onHit?.invoke(option, center.first, center.second)
                        return StepResult(option, true, "Đã bấm \"$option\" (màn hình giữ nguyên)")
                    }
                    // Bấm nhưng không đổi → chạm cử chỉ tại tâm node rồi so lại.
                    if (center != null) {
                        if (!service.tapAndWait(center.first, center.second)) {
                            lastClickError = CapCutAccessibilityService.lastGestureError
                                ?: "cử chỉ chạm không hoàn tất"
                        }
                        delay(700)
                        if (service.screenSignature() != before) {
                            onHit?.invoke(option, center.first, center.second)
                            return StepResult(option, true, "Đã chạm \"$option\" bằng cử chỉ ✓ màn hình đã đổi")
                        }
                    }
                }
            }
            tick++
            // Thanh công cụ CapCut là RecyclerView NGANG → phải vuốt ngang mới thấy nút.
            if (tick == 4 || tick == 11) service.scrollToolbar(true)
            if (tick == 8) service.scrollForwardVerified()
            delay(350)
        }

        return when {
            clickedOnce -> StepResult(
                foundLabel ?: clean.first(), false,
                "Đã bấm \"${foundLabel ?: clean.first()}\" nhưng màn hình chưa đổi. Đang có: " + screenSnapshot(10)
            )
            foundLabel != null -> StepResult(
                foundLabel, false,
                "Thấy \"$foundLabel\" nhưng KHÔNG bấm được: " +
                    (lastClickError ?: "node không nhận thao tác") +
                    ". Đang có: " + screenSnapshot(10)
            )
            else -> StepResult(
                clean.first(), false,
                "Không thấy nút " + clean.joinToString("/") + ". Đang có: " + screenSnapshot(10)
            )
        }
    }

    /** Giữ API cũ cho UI/self-test. */
    suspend fun clickText(
        vararg options: String,
        timeoutMs: Long = 8_000,
        onProgress: ((String) -> Unit)? = null
    ): StepResult = clickVerified(options.toList(), timeoutMs, requireChange = false, onProgress = onProgress)

    private suspend fun tryClick(
        vararg options: String,
        timeoutMs: Long = 2_500
    ): StepResult? {
        val r = clickVerified(options.toList(), timeoutMs = timeoutMs)
        return if (r.ok) r else null
    }

    /** Ảnh chụp nhanh những gì trợ năng đang đọc được — để log không còn "trống". */
    fun screenSnapshot(limit: Int = 15): String {
        val service = CapCutAccessibilityService.instance
            ?: return "Chưa bật trợ năng"
        val texts = service.visibleTexts()
        return if (texts.isEmpty()) "(không đọc được thành phần nào)"
        else texts.take(limit).joinToString(" | ")
    }

    // ─────────────────────────── AI CHỌN NHÃN ───────────────────────────

    /**
     * Khi bộ nhãn cứng không khớp (CapCut đổi ngôn ngữ/giao diện), hỏi AI chọn
     * đúng một nhãn TRONG CHÍNH danh sách đang hiển thị. Không bao giờ bịa nhãn:
     * kết quả phải khớp một phần tử có thật trên màn hình.
     */
    private suspend fun aiPickLabel(goal: String, visible: List<String>): String? {
        val r = router ?: return null
        val pool = visible.filter { it.length in 1..40 }.distinct().take(80)
        if (pool.isEmpty()) return null
        return runCatching {
            val system = "Bạn là bộ điều khiển giao diện Android. Chỉ trả về JSON đúng định dạng."
            val prompt = buildString {
                append("Mục tiêu: ").append(goal).append('\n')
                append("Các nhãn đang hiển thị trên màn hình CapCut:\n")
                pool.forEach { append("- ").append(it).append('\n') }
                append("\nChọn ĐÚNG MỘT nhãn trong danh sách trên cần bấm để đạt mục tiêu. ")
                append("Nếu không có nhãn nào phù hợp, trả chuỗi rỗng. ")
                append("Trả về JSON: {\"label\":\"...\"}")
            }
            val raw = r.ask(Capabilities.FAST, listOf(AiMessage("user", prompt)), system, jsonMode = true)
            val label = Regex("\"label\"\\s*:\\s*\"([^\"]*)\"").find(raw)
                ?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (label.isEmpty()) null
            else pool.firstOrNull { it.equals(label, ignoreCase = true) }
                ?: pool.firstOrNull { it.contains(label, ignoreCase = true) }
        }.getOrNull()
    }

    // ─────────────────────────── NHẬP MEDIA / VÀO EDITOR ───────────────────────────

    private val addLabels = listOf(
        "Thêm", "Add", "Nhập", "Import", "Tạo dự án", "New project", "Dự án mới",
        "Bắt đầu tạo", "Start creating", "Chọn video", "Select", "Chọn ảnh",
        "Chọn mục", "Chọn tệp", "Chọn clip", "＋", "+",
        "Thêm vào dự án", "Add to project", "Tạo mới", "Create new", "Video",
        "Ảnh và video", "Photos and videos", "Thư viện", "Gallery"
    )

    private val confirmImportLabels = listOf(
        "✓", "Nhập", "Import", "Thêm (", "Add (", "Tiếp theo", "Next", "Xong",
        "Done", "Chọn", "Select", "Bắt đầu", "Start",
        "Thêm vào dự án", "Add to project", "OK", "Đồng ý", "Cho phép", "Allow",
        "Chọn tất cả", "Select all", "Hoàn tất", "Finish"
    )

    /**
     * Luồng nhập media: bấm "Thêm/Add/Tạo dự án" → màn hình chọn clip →
     * bấm "✓/Nhập/Thêm (n)/Tiếp theo" để vào editor.
     */
    private suspend fun ensureImported(onStep: (StepResult) -> Unit): Boolean {
        val add = clickVerified(addLabels, timeoutMs = 9_000, requireChange = true) { msg ->
            onStep(StepResult("Đang tìm nút nhập", true, msg, progress = true))
        }
        onStep(add)
        if (!add.ok) {
            // Thử AI chọn nhãn nếu bộ nhãn cứng không khớp.
            val pick = aiPickLabel("mở trình chọn video / tạo dự án mới", visibleTexts())
            if (pick != null) {
                val r = clickVerified(listOf(pick), timeoutMs = 4_000, requireChange = true)
                onStep(StepResult("AI chọn nhãn nhập", r.ok, "AI chọn \"$pick\" — ${r.detail}"))
                if (!r.ok) return false
            } else return false
        }
        delay(900)
        val confirm = clickVerified(confirmImportLabels, timeoutMs = 6_000, requireChange = false)
        onStep(StepResult("Xác nhận nhập", confirm.ok, confirm.detail))
        delay(1_200)
        return true
    }

    /** Màn hình hiện tại có phải editor (có Xuất/Export + thanh công cụ) không. */
    private fun looksLikeEditor(): Boolean {
        val texts = CapCutAccessibilityService.instance?.visibleTexts().orEmpty()
        if (texts.isEmpty()) return false
        val hasExport = texts.any { it.contains("Xuất", true) || it.contains("Export", true) }
        val hasTool = texts.any {
            it.contains("Phụ đề", true) || it.contains("Text", true) ||
                it.contains("Âm thanh", true) || it.contains("Audio", true) ||
                it.contains("Hiệu ứng", true) || it.contains("Effects", true) ||
                it.contains("Chuyển cảnh", true) || it.contains("Transition", true)
        }
        return hasExport || hasTool
    }

    /** Nếu chưa ở editor thì cố mở một dự án (bấm Thêm/Add). */
    private suspend fun ensureEditor(onStep: (StepResult) -> Unit): Boolean {
        if (looksLikeEditor()) {
            onStep(StepResult("Đang ở editor", true, "Đã nhận diện thanh công cụ CapCut"))
            return true
        }
        onStep(StepResult("Vào editor", true, "Chưa thấy thanh công cụ — thử mở dự án...", progress = true))
        val r = clickVerified(addLabels, timeoutMs = 7_000, requireChange = true)
        onStep(StepResult("Vào editor", r.ok, r.detail))
        delay(1_000)
        if (r.ok) {
            val confirm = clickVerified(confirmImportLabels, timeoutMs = 4_000)
            onStep(StepResult("Xác nhận vào editor", confirm.ok, confirm.detail))
            delay(800)
        }
        return looksLikeEditor()
    }

    private fun visibleTexts(): List<String> =
        CapCutAccessibilityService.instance?.visibleTexts().orEmpty()

    // ─────────────────────────── NHÓM NHÃN THEO CHỨC NĂNG ───────────────────────────

    private fun candidatesFor(step: String, raw: String): List<String> = when {
        step.contains("phụ đề") || step.contains("caption") || step.contains("subtitle") ||
            step.contains("chữ") || step.contains("văn bản") -> listOf(
            "Phụ đề", "Captions", "Auto captions", "Phụ đề tự động", "Nhận dạng giọng nói",
            "Văn bản", "Text", "Chữ", "Tự động tạo phụ đề"
        )
        step.contains("xuất") || step.contains("export") -> listOf(
            "Xuất", "Export", "Xuất video", "Lưu", "Save"
        )
        step.contains("nhạc") || step.contains("music") || step.contains("âm thanh") ||
            step.contains("audio") -> listOf(
            "Âm thanh", "Audio", "Nhạc", "Music", "Thêm âm thanh", "Add audio", "Âm thanh gốc"
        )
        step.contains("cắt") || step.contains("trim") || step.contains("split") ||
            step.contains("chia") || step.contains("tách") -> listOf(
            "Cắt", "Split", "Chia", "Tách", "Trim", "Chia cắt"
        )
        step.contains("hiệu ứng") || step.contains("effect") -> listOf(
            "Hiệu ứng", "Effects", "Hiệu ứng hình ảnh"
        )
        step.contains("chuyển cảnh") || step.contains("transition") -> listOf(
            "Chuyển cảnh", "Transition", "Hiệu ứng chuyển cảnh"
        )
        step.contains("tốc độ") || step.contains("speed") -> listOf("Tốc độ", "Speed")
        step.contains("tỉ lệ") || step.contains("tỷ lệ") || step.contains("ratio") -> listOf(
            "Tỉ lệ khung hình", "Tỷ lệ", "Aspect ratio", "Định dạng"
        )
        step.contains("sticker") || step.contains("nhãn dán") -> listOf("Sticker", "Nhãn dán")
        step.contains("lọc") || step.contains("filter") -> listOf("Bộ lọc", "Filters", "Lọc")
        step.contains("zoom") || step.contains("phóng to") -> listOf("Phóng to", "Zoom", "Thu phóng")
        step.contains("lưu") || step.contains("save") -> listOf("Lưu", "Save", "Lưu dự án")
        else -> (listOf(raw) + raw.split(" ").filter { it.length > 3 }).distinct()
    }

    private fun defaultSteps(plan: EditPlan): List<String> = buildList {
        if (plan.subtitles.enabled) add("phụ đề")
        if (plan.audio.backgroundMusic != null) add("nhạc")
        if (plan.effects.isNotEmpty()) add("hiệu ứng")
        if (plan.capcut.autoExport) add("xuất")
        if (isEmpty()) {
            add("phụ đề")
            add("xuất")
        }
    }

    // ─────────────────────────── ĐỌC MÀN HÌNH ───────────────────────────

    /** Nút "Đọc màn hình": trả về package + các thành phần đang hiển thị. */
    fun readScreen(): StepResult {
        val service = CapCutAccessibilityService.instance
            ?: return StepResult(
                "Đọc màn hình", false,
                "Chưa bật trợ năng. Cài đặt → Trợ năng → NANG AI EDITOR (nếu mờ: Cho phép cài đặt bị hạn chế)."
            )
        val pkg = service.activePackage()
        val texts = service.visibleTexts()
        val gesture = if (service.canPerformGestures()) "cử chỉ OK" else "cử chỉ BỊ CHẶN"
        val detail = if (texts.isEmpty()) {
            "Không đọc được thành phần nào (package: ${pkg.ifBlank { "?" }}, $gesture). " +
                "Thử tắt/bật lại trợ năng hoặc cấp 'Cho phép cài đặt bị hạn chế'."
        } else {
            "package ${pkg.ifBlank { "?" }} • $gesture • " + texts.take(25).joinToString(" | ")
        }
        return StepResult("Đọc màn hình", texts.isNotEmpty(), detail)
    }

    /** Chỉ mở CapCut và đọc màn hình (không bấm kịch bản). */
    suspend fun openCapCutOnly(pkg: String, onStep: (StepResult) -> Unit = {}): List<StepResult> {
        val results = mutableListOf<StepResult>()
        fun emit(r: StepResult) { results.add(r); onStep(r) }

        val service = CapCutAccessibilityService.instance
        if (service == null) {
            emit(
                StepResult(
                    "Trợ năng", false,
                    if (serviceEnabled())
                        "Đã bật trong Cài đặt nhưng chưa kết nối. Tắt rồi bật lại NANG AI EDITOR."
                    else
                        "Chưa bật. Cài đặt → Trợ năng → NANG AI EDITOR."
                )
            )
            return results
        }
        val real = detectCapCutPackage(pkg)
        if (real == null) {
            emit(StepResult("Tìm CapCut", false, "Không thấy CapCut trên máy"))
            return results
        }
        emit(StepResult("Tìm CapCut", true, "$real (${appLabel(real)})"))
        val opened = openCapCut(real)
        emit(StepResult("Mở CapCut", opened, if (opened) "Đang mở $real" else "Không mở được"))
        if (!opened) return results
        val up = waitForCapCut(real, 15_000)
        emit(
            StepResult(
                "CapCut foreground", up,
                if (up) "Đã lên (${service.activePackage()})"
                else "Chưa lên, đang ở: ${service.activePackage().ifBlank { "?" }}"
            )
        )
        emit(StepResult("Màn hình", true, screenSnapshot()))
        return results
    }

    // ─────────────────────────── CHẠY KỊCH BẢN ───────────────────────────

    suspend fun runPlan(
        plan: EditPlan,
        mediaPaths: List<String>,
        pkg: String,
        onStep: (StepResult) -> Unit = {}
    ): List<StepResult> {
        val results = mutableListOf<StepResult>()
        fun emit(r: StepResult) {
            results.add(r)
            lastStatus = "${r.step} — ${r.detail}"
            onStep(r)
        }

        cancelled = false
        emit(StepResult("Bắt đầu", true, "Kiểm tra dịch vụ trợ năng...", progress = true))

        val service = CapCutAccessibilityService.instance
        if (service == null) {
            val detail = if (serviceEnabled()) {
                "Đã bật trong Cài đặt nhưng dịch vụ chưa kết nối. Tắt rồi bật lại 'NANG AI EDITOR' trong Trợ năng."
            } else {
                "Chưa bật. Cài đặt → Trợ năng → NANG AI EDITOR. Nếu công tắc bị mờ: " +
                    "App info → ⋮ → Cho phép cài đặt bị hạn chế (Allow restricted settings)."
            }
            emit(StepResult("Trợ năng", false, detail))
            emit(StepResult("Mở Cài đặt trợ năng", true, "Đang mở...", progress = true))
            openAccessibilitySettings()
            return results
        }
        emit(StepResult("Trợ năng", true, "Đã kết nối"))

        // Quyền thao tác cử chỉ — điều kiện sống còn để chạm được CapCut.
        if (!service.canPerformGestures()) {
            emit(
                StepResult(
                    "Quyền thao tác cử chỉ", false,
                    "Dịch vụ KHÔNG có CAPABILITY_CAN_PERFORM_GESTURES. Bản APK này phải khai báo " +
                        "canPerformGestures=\"true\". Hãy cài lại bản 1.2.6 trở lên, rồi tắt/bật lại trợ năng."
                )
            )
        } else {
            emit(StepResult("Quyền thao tác cử chỉ", true, "dispatchGesture() sẵn sàng ✓"))
        }

        val installed = installedCapCutPackages()
        val realPkg = detectCapCutPackage(pkg)
        if (realPkg == null) {
            emit(
                StepResult(
                    "Tìm CapCut", false,
                    "Không thấy CapCut trên máy.\n" + diagnose()
                )
            )
            return results
        }
        emit(
            StepResult(
                "Tìm CapCut", true,
                "$realPkg (${appLabel(realPkg)})" +
                    if (installed.size > 1) " • thấy ${installed.size} bản: ${installed.joinToString(", ")}" else ""
            )
        )
        if (!CapCutAccessibilityService.isCapCutPackage(realPkg)) {
            emit(StepResult("An toàn", false, "Chỉ điều khiển CapCut, không điều khiển app khác"))
            return results
        }

        // 1) Đưa media vào CapCut (hoặc mở CapCut nếu không có media).
        if (mediaPaths.isNotEmpty()) {
            val share = shareMediaToCapCut(mediaPaths, realPkg)
            emit(StepResult("Nhập media", share.ok, share.reason))
            if (!share.ok) {
                val opened = openCapCut(realPkg)
                emit(
                    StepResult(
                        "Mở CapCut trực tiếp", opened,
                        if (opened) "Đã mở $realPkg — nhập video thủ công trong CapCut"
                        else "Không mở được $realPkg. Chạy 'Chẩn đoán CapCut' để xem lý do."
                    )
                )
                if (!opened) return results
            }
            emit(StepResult("Chờ CapCut", true, "Đang chờ CapCut mở...", progress = true))
            val up = waitForCapCut(realPkg, 15_000)
            emit(
                StepResult(
                    "CapCut foreground", up,
                    if (up) "Đã lên (${service.activePackage()})"
                    else "Chưa lên, đang ở: ${service.activePackage().ifBlank { "?" }}"
                )
            )
            emit(StepResult("Màn hình", true, screenSnapshot()))
            // Hộp thoại quyền của hệ thống có thể chắn trước.
            tryClick("Cho phép", "Allow", "Đồng ý", "While using the app", "OK", timeoutMs = 2_500)
                ?.let { emit(StepResult("Quyền hệ thống", true, it.detail)) }
            ensureImported { emit(it) }
        } else {
            val opened = openCapCut(realPkg)
            emit(StepResult("Mở CapCut", opened, if (opened) "Đang mở $realPkg" else "Không mở được"))
            if (!opened) return results
            val up = waitForCapCut(realPkg, 15_000)
            emit(
                StepResult(
                    "CapCut foreground", up,
                    if (up) "Đã lên (${service.activePackage()})"
                    else "Chưa lên, đang ở: ${service.activePackage().ifBlank { "?" }}"
                )
            )
            emit(StepResult("Màn hình", true, screenSnapshot()))
            ensureEditor { emit(it) }
        }

        if (cancelled) {
            emit(StepResult("Dừng", false, "Đã dừng theo yêu cầu của bạn"))
            return results
        }
        gateWait("sau khi nhập media / vào editor") { emit(it) }

        // 2) Template (tuỳ chọn).
        plan.capcut.template?.let { template ->
            emit(StepResult("Template", true, "Tìm '$template'", progress = true))
            emit(clickVerified(listOf("Template", "Mẫu", "Templates"), timeoutMs = 5_000))
            emit(clickVerified(listOf("Tìm kiếm", "Search", "Tìm template"), timeoutMs = 4_000))
            val svc = CapCutAccessibilityService.instance
            if (svc?.setTextInFocused(template) != true) svc?.setTextInAnyField(template)
            delay(600)
            emit(clickVerified(listOf("Tìm", "Search"), timeoutMs = 3_000))
            delay(1_200)
            emit(clickVerified(listOf(template, "Dùng", "Sử dụng", "Use"), timeoutMs = 5_000))
        }

        // 3) Các bước AI — KHÔNG dừng cả kịch bản khi một bước trượt.
        val steps = plan.capcut.steps.ifEmpty { defaultSteps(plan) }
        emit(StepResult("Kịch bản", true, "${steps.size} bước: ${steps.joinToString(" → ")}"))

        var okCount = 0
        steps.forEachIndexed { index, raw ->
            if (cancelled) {
                emit(StepResult("Dừng", false, "Đã dừng ở bước ${index + 1}/${steps.size} theo yêu cầu"))
                return results
            }
            gateWait("bước ${index + 1}/${steps.size}: $raw") { emit(it) }
            val step = raw.lowercase()
            emit(StepResult("Bước ${index + 1}/${steps.size}", true, raw, progress = true))

            // ─── ƯU TIÊN KỸ NĂNG ───
            // Bước "phụ đề" không phải một cú bấm: nó là cả một quy trình
            // (mở bảng → tự động tạo → chọn ngôn ngữ → Tạo → chờ nhận dạng → Xong).
            // Bản cũ bấm một lần rồi đi tiếp nên người dùng thấy "kẹt ở phần phụ đề".
            val skill = CapCutSkills.forStep(raw)
            if (skill != null) {
                emit(
                    StepResult(
                        "Bước ${index + 1}/${steps.size} → kỹ năng", true,
                        "${skill.title}: ${skill.steps.size} bước con", progress = true
                    )
                )
                val (okN, failN) = runSkill(skill) { emit(it) }
                if (okN > 0) okCount++
                if (failN > 0 && okN == 0) {
                    emit(
                        StepResult(
                            "Bước ${index + 1} — gợi ý", false,
                            "Kỹ năng \"${skill.title}\" chưa chạy được. Nếu CapCut đang ở màn hình khác, " +
                                "bấm ← quay lại thanh công cụ rồi chạy lại. Hoặc bật \"Chế độ học\", " +
                                "tự tay bấm đúng các nút một lần — NANG sẽ nhớ đường đi."
                        )
                    )
                }
                delay(300)
                return@forEachIndexed
            }

            val candidates = (
                knowledge.labelsFor(Purpose.of(raw), visibleTexts()) + candidatesFor(step, raw)
                ).distinct()

            var result = clickVerified(candidates, timeoutMs = 7_000, requireChange = false) { msg ->
                emit(StepResult("Bước ${index + 1} — tìm nút", true, msg, progress = true))
            }

            // Fallback: AI chọn nhãn từ chính text đang hiển thị.
            if (!result.ok) {
                val visible = visibleTexts()
                emit(
                    StepResult(
                        "Bước ${index + 1} — AI chọn nhãn", true,
                        "Không khớp từ khoá, hỏi AI trong ${visible.size} nhãn đang hiển thị...",
                        progress = true
                    )
                )
                val pick = aiPickLabel(raw, visible)
                if (pick != null) {
                    result = clickVerified(listOf(pick), timeoutMs = 4_000, requireChange = false)
                    emit(StepResult("Bước ${index + 1} — AI chọn", result.ok, "AI chọn \"$pick\" — ${result.detail}"))
                } else {
                    emit(
                        StepResult(
                            "Bước ${index + 1} — AI chọn nhãn", false,
                            if (router == null) "Chưa có AI để hỏi (chưa thêm API key)."
                            else "AI không thấy nhãn phù hợp trong ${visible.size} nhãn."
                        )
                    )
                }
            }

            emit(result)
            if (result.ok) okCount++
            delay(500)
        }

        // 4) Xuất video.
        if (cancelled) {
            emit(StepResult("Dừng", false, "Đã dừng trước khi xuất video"))
            return results
        }
        gateWait("trước khi xuất video") { emit(it) }
        if (plan.capcut.autoExport) {
            emit(StepResult("Xuất video", true, "Đang mở màn hình xuất...", progress = true))
            emit(clickVerified(listOf("Xuất", "Export", "Xuất video"), timeoutMs = 6_000))
            delay(1_500)
            emit(clickVerified(listOf("Xuất video", "Export", "Lưu", "Save", "Done", "Xong"), timeoutMs = 6_000))
        }

        // 5) Tổng kết.
        emit(
            StepResult(
                "Tổng kết",
                okCount > 0 || steps.isEmpty(),
                "Hoàn tất $okCount/${steps.size} bước. " +
                    if (okCount < steps.size) "Các bước trượt đã ghi rõ lý do ở trên — bấm lại nút để thử tiếp." else "Toàn bộ bước đã chạy."
            )
        )
        return results
    }

    // ───────────────────── API THAO TÁC THỦ CÔNG ─────────────────────

    /** Chạm theo tỉ lệ màn hình (0f..1f) — dùng khi CapCut có vùng không có node. */
    suspend fun tapFraction(fx: Float, fy: Float): StepResult {
        val svc = CapCutAccessibilityService.instance
            ?: return StepResult("Chạm", false, "Chưa bật trợ năng")
        val ok = svc.tapFraction(fx, fy)
        return StepResult(
            "Chạm (${(fx * 100).toInt()}%, ${(fy * 100).toInt()}%)",
            ok,
            if (ok) "Đã chạm ✓" else (CapCutAccessibilityService.lastGestureError ?: "Chạm thất bại")
        )
    }

    /** Vuốt theo tỉ lệ màn hình. */
    suspend fun swipeFraction(
        fromX: Float, fromY: Float, toX: Float, toY: Float,
        durationMs: Long = 400L
    ): StepResult {
        val svc = CapCutAccessibilityService.instance
            ?: return StepResult("Vuốt", false, "Chưa bật trợ năng")
        val (w, h) = svc.screenSize()
        val ok = svc.swipeFromTo(
            (w * fromX).toInt(), (h * fromY).toInt(),
            (w * toX).toInt(), (h * toY).toInt(),
            durationMs
        )
        return StepResult(
            "Vuốt", ok,
            if (ok) "Đã vuốt ✓" else (CapCutAccessibilityService.lastGestureError ?: "Vuốt thất bại")
        )
    }

    /** Cuộn ngang thanh công cụ CapCut (Cắt / Văn bản / Phụ đề / Hiệu ứng ...). */
    suspend fun scrollToolbar(forward: Boolean = true): StepResult {
        val svc = CapCutAccessibilityService.instance
            ?: return StepResult("Cuộn thanh công cụ", false, "Chưa bật trợ năng")
        val ok = svc.scrollToolbar(forward)
        return StepResult(
            "Cuộn thanh công cụ", ok,
            if (ok) "Đã cuộn ${if (forward) "phải" else "trái"} ✓" else "Không cuộn được"
        )
    }

    /** Dump cây giao diện MỌI cửa sổ để chẩn đoán vì sao không thấy nút. */
    fun dumpAllWindows(): String =
        CapCutAccessibilityService.instance?.dumpAllWindows(400)
            ?: "Chưa bật trợ năng"

    fun screenSummary(): String {
        val texts = CapCutAccessibilityService.instance?.visibleTexts().orEmpty()
        if (texts.isEmpty()) {
            return "Không đọc được màn hình (chưa bật trợ năng, hoặc app đang bảo vệ nội dung)."
        }
        return texts.take(60).joinToString(" | ")
    }

    companion object {
        /** Dòng trạng thái mới nhất — bảng nổi đọc để hiển thị khi CapCut đang mở. */
        @Volatile
        var lastStatus: String = ""
    }
}
