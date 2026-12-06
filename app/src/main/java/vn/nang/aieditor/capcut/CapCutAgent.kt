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
 * chọn template, bật phụ đề tự động, xuất video. Mọi bước đều có retry + log,
 * và dừng lại khi màn hình không khớp thay vì bấm mò.
 */
class CapCutAgent(private val context: Context) {

    data class StepResult(val step: String, val ok: Boolean, val detail: String)

    fun serviceConnected(): Boolean = CapCutAccessibilityService.connected()

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun isCapCutInstalled(pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    fun openCapCut(pkg: String): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching { context.startActivity(launch); true }.getOrDefault(false)
    }

    /** Danh sách package CapCut đã biết (quốc tế, Trung Quốc, bản mod phổ biến). */
    private val capCutCandidates = listOf(
        "com.lemon.lvoverseas",
        "com.lemon.lv",
        "com.lemon.lvoverseas.intl",
        "com.lemon.capcut"
    )

    /** Tự dò CapCut đang cài trên máy thay vì tin vào một package cố định. */
    fun detectCapCutPackage(preferred: String = ""): String? {
        if (preferred.isNotBlank() && isCapCutInstalled(preferred)) return preferred
        return capCutCandidates.firstOrNull { isCapCutInstalled(it) }
    }

    /** Cách ổn định nhất để đưa video vào CapCut: share nhiều file qua FileProvider. */
    fun shareMediaToCapCut(paths: List<String>, pkg: String): Boolean {
        if (paths.isEmpty()) return false
        val authority = "${context.packageName}.files"
        val uris = ArrayList<Uri>()
        paths.forEach { p ->
            runCatching {
                val file = File(p)
                if (file.exists()) uris.add(FileProvider.getUriForFile(context, authority, file))
            }
        }
        if (uris.isEmpty()) return false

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
        // BẮT BUỘC trên Android 11+: nếu chỉ đặt EXTRA_STREAM mà không có ClipData,
        // quyền đọc URI không được cấp và CapCut mở lên nhưng không nhập được video.
        intent.clipData = ClipData.newRawUri("video", uris[0]).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK
        )

        // Cấp quyền tường minh cho CapCut (một số ROM/Oppo chặn grant qua intent).
        runCatching {
            uris.forEach { uri ->
                context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val targeted = Intent(intent).setPackage(pkg)
        val ok = runCatching { context.startActivity(targeted); true }.getOrDefault(false)
        if (ok) return true

        // Fallback: để hệ thống chọn app nhận (người dùng bấm CapCut trong hộp thoại).
        return runCatching { context.startActivity(Intent.createChooser(intent, "Nhập video vào CapCut")); true }
            .getOrDefault(false)
    }

    suspend fun waitForText(text: String, timeoutMs: Long = 12_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (CapCutAccessibilityService.instance?.find(text = text) != null) return true
            delay(400)
        }
        return false
    }

    suspend fun clickText(vararg options: String, timeoutMs: Long = 10_000): StepResult {
        val service = CapCutAccessibilityService.instance
            ?: return StepResult(options.first(), false, "Chưa bật dịch vụ trợ năng")
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            for (option in options) {
                val node = service.find(text = option) ?: continue
                if (service.clickNode(node)) {
                    delay(600)
                    return StepResult(option, true, "Đã bấm '$option'")
                }
            }
            delay(500)
        }
        return StepResult(options.first(), false, "Không thấy nút ${options.joinToString("/")}")
    }

    suspend fun runPlan(plan: EditPlan, mediaPaths: List<String>, pkg: String): List<StepResult> {
        val results = mutableListOf<StepResult>()
        if (!serviceConnected()) {
            return listOf(StepResult("Kiểm tra trợ năng", false, "Bật NANG AI trong Cài đặt → Trợ năng trước"))
        }
        if (!isCapCutInstalled(pkg)) {
            return listOf(StepResult("Kiểm tra CapCut", false, "Không thấy CapCut ($pkg) trên máy"))
        }
        if (pkg !in CapCutAccessibilityService.ALLOWED_PACKAGES) {
            return listOf(StepResult("Kiểm tra an toàn", false, "Chỉ cho phép điều khiển CapCut, không điều khiển app khác"))
        }
        // Dò lại package thực tế đang cài (bản quốc tế / Trung Quốc / mod)
        val realPkg = detectCapCutPackage(pkg) ?: pkg

        if (mediaPaths.isNotEmpty()) {
            val shared = shareMediaToCapCut(mediaPaths, realPkg)
            results.add(StepResult("Nhập media vào CapCut", shared, if (shared) "${mediaPaths.size} file" else "Không gửi được"))
            if (!shared) return results
            // Chờ CapCut nạp xong rồi xác nhận bước nhập (UI khác nhau giữa các bản)
            delay(3500)
            results.add(clickText("Thêm", "Add", "Nhập", "Import", "Tạo dự án", "New project", timeoutMs = 6000))
        } else if (openCapCut(realPkg)) {
            results.add(StepResult("Mở CapCut", true, "Đã mở"))
            delay(2500)
        }

        plan.capcut.template?.let { template ->
            results.add(clickText("Template", "Mẫu", "Templates"))
            results.add(clickText("Tìm kiếm", "Search", "Tìm template"))
            CapCutAccessibilityService.instance?.setTextInFocused(template)
            delay(500)
            results.add(clickText("Tìm", "Search"))
            delay(1200)
            results.add(clickText(template, "Dùng", "Sử dụng", "Use"))
        }

        val steps = plan.capcut.steps.ifEmpty {
            // Không có kịch bản AI -> dùng chuỗi thao tác tối thiểu để vẫn "làm gì đó"
            listOf("phụ đề", "xuất")
        }
        steps.forEach { raw ->
            val step = raw.lowercase()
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
            results.add(result)
            delay(400)
            if (!result.ok) {
                // Màn hình khác phiên bản CapCut -> dừng, trả log để người dùng xử lý
                val onScreen = CapCutAccessibilityService.instance?.visibleTexts().orEmpty().take(12)
                results.add(
                    StepResult(
                        "Dừng kịch bản", false,
                        "Không tìm thấy \"$raw\". Màn hình đang có: " +
                            if (onScreen.isEmpty()) "(không đọc được - kiểm tra trợ năng)" else onScreen.joinToString(" | ")
                    )
                )
                return results
            }
        }

        if (plan.capcut.autoExport) {
            results.add(clickText("Xuất", "Export"))
            delay(1500)
            results.add(clickText("Xuất video", "Export", "Lưu", "Done"))
        }
        return results
    }

    fun screenSummary(): String {
        val texts = CapCutAccessibilityService.instance?.visibleTexts().orEmpty()
        if (texts.isEmpty()) return "Không đọc được màn hình (chưa bật trợ năng hoặc app đang bảo vệ nội dung)."
        return texts.take(60).joinToString(" | ")
    }
}
