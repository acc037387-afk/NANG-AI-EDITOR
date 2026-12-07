package vn.nang.aieditor.capcut

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import vn.nang.aieditor.editor.EditPlan
import java.io.File

/**
 * Điều khiển CapCut theo kịch bản: mở app, nhập media qua share intent,
 * chọn template, bật phụ đề tự động, xuất video.
 *
 * Mọi bước được phát ra ngay qua callback `onStep` để UI hiển thị tiến trình
 * theo thời gian thực (trước đây chỉ trả về một lần khi xong nên người dùng
 * thấy "không hiện gì cả").
 */
class CapCutAgent(private val context: Context) {

    data class StepResult(
        val step: String,
        val ok: Boolean,
        val detail: String,
        /** true = đang chạy, chưa phải kết quả cuối (UI hiển thị dấu …) */
        val progress: Boolean = false
    )

    fun serviceConnected(): Boolean = CapCutAccessibilityService.connected()

    fun serviceEnabled(): Boolean = CapCutAccessibilityService.enabledInSettings(context)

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

    /** Intent mở app: ưu tiên launcher intent, nếu không có thì tự tìm activity LAUNCHER của package. */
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

    data class ShareOutcome(val ok: Boolean, val reason: String)

    /**
     * Đưa video vào CapCut qua FileProvider.
     *
     * Quan trọng: KHÔNG có fallback `createChooser`. Trước đây khi CapCut không
     * khai báo nhận `ACTION_SEND video/mp4`, intent không giải được và trên
     * ColorOS/OPPO hệ thống chặn lại bằng App Market → người dùng bị đẩy sang
     * màn hình "tải app". Nay kiểm tra resolve trước, không giải được thì báo
     * rõ và để agent mở CapCut bình thường.
     */
    fun shareMediaToCapCut(paths: List<String>, pkg: String): ShareOutcome {
        if (paths.isEmpty()) return ShareOutcome(false, "Không có video nào để nhập")
        val authority = "${context.packageName}.files"
        val uris = ArrayList<Uri>()
        paths.forEach { p ->
            runCatching {
                val file = File(p)
                if (file.exists()) uris.add(FileProvider.getUriForFile(context, authority, file))
            }
        }
        if (uris.isEmpty()) return ShareOutcome(false, "Không tạo được URI cho video (file đã bị xoá?)")

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "video/mp4"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        // BẮT BUỘC trên Android 11+: thiếu ClipData thì quyền đọc URI không được cấp.
        intent.clipData = ClipData.newRawUri("video", uris[0]).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK
        )

        val targeted = Intent(intent).setPackage(pkg)
        val pm = context.packageManager
        val resolved = runCatching { pm.resolveActivity(targeted, 0) }.getOrNull()
        if (resolved == null) {
            return ShareOutcome(
                false,
                "$pkg không nhận chia sẻ video/mp4 — sẽ mở CapCut trực tiếp thay vì chia sẻ"
            )
        }

        // Cấp quyền tường minh (một số ROM/Oppo chặn grant qua intent).
        runCatching {
            uris.forEach { uri ->
                context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val ok = runCatching { context.startActivity(targeted); true }.getOrDefault(false)
        return if (ok) ShareOutcome(true, "${uris.size} file → $pkg")
        else ShareOutcome(false, "Không mở được trình nhận chia sẻ của $pkg")
    }

    /** Chẩn đoán: liệt kê mọi app giống CapCut trên máy + khả năng mở/chia sẻ. */
    fun diagnose(): String {
        val pm = context.packageManager
        val pkgs = installedCapCutPackages()
        if (pkgs.isEmpty()) {
            return "Không thấy app nào giống CapCut. Đã dò: ${capCutCandidates.joinToString(", ")} " +
                "+ quét launcher + quét app nhận video/mp4."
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

    suspend fun clickText(
        vararg options: String,
        timeoutMs: Long = 8_000,
        onProgress: ((String) -> Unit)? = null
    ): StepResult {
        val service = CapCutAccessibilityService.instance
            ?: return StepResult(options.first(), false, "Chưa bật dịch vụ trợ năng")
        onProgress?.invoke("Đang tìm: " + options.joinToString(" / "))
        val end = System.currentTimeMillis() + timeoutMs
        var tick = 0
        while (System.currentTimeMillis() < end) {
            for (option in options) {
                val node = service.find(text = option) ?: service.find(description = option)
                if (node != null && service.clickNode(node)) {
                    delay(500)
                    return StepResult(option, true, "Đã bấm '$option'")
                }
            }
            tick++
            // Sau ~2.4s không thấy: thử cuộn thanh công cụ dưới của CapCut
            if (tick == 6) service.scrollForward()
            delay(400)
        }
        return StepResult(options.first(), false, "Không thấy nút " + options.joinToString("/"))
    }

    private suspend fun tryClick(
        vararg options: String,
        timeoutMs: Long = 2_500
    ): StepResult? {
        val r = clickText(*options, timeoutMs = timeoutMs)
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

    /** Nút "Đọc màn hình": trả về package + các thành phần đang hiển thị. */
    fun readScreen(): StepResult {
        val service = CapCutAccessibilityService.instance
            ?: return StepResult(
                "Đọc màn hình", false,
                "Chưa bật trợ năng. Cài đặt → Trợ năng → NANG AI EDITOR (nếu mờ: Cho phép cài đặt bị hạn chế)."
            )
        val pkg = service.activePackage()
        val texts = service.visibleTexts()
        val detail = if (texts.isEmpty()) {
            "Không đọc được thành phần nào (package: ${pkg.ifBlank { "?" }}). " +
                "Thử tắt/bật lại trợ năng hoặc cấp 'Cho phép cài đặt bị hạn chế'."
        } else {
            "package ${pkg.ifBlank { "?" }} • " + texts.take(25).joinToString(" | ")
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

    suspend fun runPlan(
        plan: EditPlan,
        mediaPaths: List<String>,
        pkg: String,
        onStep: (StepResult) -> Unit = {}
    ): List<StepResult> {
        val results = mutableListOf<StepResult>()
        fun emit(r: StepResult) {
            results.add(r)
            onStep(r)
        }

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

        if (mediaPaths.isNotEmpty()) {
            val share = shareMediaToCapCut(mediaPaths, realPkg)
            emit(StepResult("Nhập media", share.ok, share.reason))
            if (!share.ok) {
                // Không chia sẻ được thì mở CapCut trực tiếp, KHÔNG để hệ thống
                // bật App Market/"tải app" như trước.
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
            // Hộp thoại quyền của hệ thống có thể chắn trước
            tryClick("Cho phép", "Allow", "Đồng ý", "While using the app", timeoutMs = 2_500)
                ?.let { emit(StepResult("Quyền hệ thống", true, it.detail)) }
            val imported = clickText(
                "Thêm", "Add", "Nhập", "Import", "Tạo dự án", "New project",
                "Bắt đầu tạo", "Start creating", "Chọn video", "Select",
                timeoutMs = 8_000
            ) { msg -> emit(StepResult("Đang tìm nút nhập", true, msg, progress = true)) }
            emit(imported)
            if (!imported.ok) emit(StepResult("Màn hình", true, screenSnapshot()))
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
        }

        plan.capcut.template?.let { template ->
            emit(StepResult("Template", true, "Tìm '$template'", progress = true))
            emit(clickText("Template", "Mẫu", "Templates"))
            emit(clickText("Tìm kiếm", "Search", "Tìm template"))
            CapCutAccessibilityService.instance?.setTextInFocused(template)
            delay(500)
            emit(clickText("Tìm", "Search"))
            delay(1_200)
            emit(clickText(template, "Dùng", "Sử dụng", "Use"))
        }

        val steps = plan.capcut.steps.ifEmpty {
            // Không có kịch bản AI -> dùng chuỗi thao tác tối thiểu
            listOf("phụ đề", "xuất")
        }
        emit(StepResult("Kịch bản", true, "${steps.size} bước: ${steps.joinToString(" → ")}"))

        steps.forEachIndexed { index, raw ->
            val step = raw.lowercase()
            emit(StepResult("Bước ${index + 1}/${steps.size}", true, raw, progress = true))
            val result = when {
                step.contains("phụ đề") || step.contains("caption") || step.contains("subtitle") ->
                    clickText("Phụ đề", "Text", "Văn bản", "Captions", "Auto captions")
                step.contains("xuất") || step.contains("export") ->
                    clickText("Xuất", "Export", "Lưu")
                step.contains("nhạc") || step.contains("music") ->
                    clickText("Âm thanh", "Audio", "Nhạc", "Music")
                step.contains("cắt") || step.contains("trim") || step.contains("split") ->
                    clickText("Cắt", "Split", "Chia")
                else -> clickText(raw)
            }
            emit(result)
            delay(400)
            if (!result.ok) {
                // Màn hình khác phiên bản CapCut -> dừng, trả log để người dùng xử lý
                emit(
                    StepResult(
                        "Dừng kịch bản", false,
                        "Không tìm thấy \"$raw\". Màn hình đang có: " + screenSnapshot(12)
                    )
                )
                return results
            }
        }

        if (plan.capcut.autoExport) {
            emit(StepResult("Xuất video", true, "Đang mở màn hình xuất...", progress = true))
            emit(clickText("Xuất", "Export"))
            delay(1_500)
            emit(clickText("Xuất video", "Export", "Lưu", "Done"))
        }
        return results
    }

    fun screenSummary(): String {
        val texts = CapCutAccessibilityService.instance?.visibleTexts().orEmpty()
        if (texts.isEmpty()) {
            return "Không đọc được màn hình (chưa bật trợ năng, hoặc app đang bảo vệ nội dung)."
        }
        return texts.take(60).joinToString(" | ")
    }
}
