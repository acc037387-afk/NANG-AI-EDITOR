package vn.nang.aieditor.agent

import android.content.Context
import android.os.Build
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Capabilities
import vn.nang.aieditor.capcut.CapCutAccessibilityService
import java.io.File

/**
 * Bộ tự kiểm tra (v1.4.2).
 *
 * Vì sao có file này: người dùng báo "không gửi được file log". Thay vì bắt họ
 * xuất file rồi upload, app tự thu thập mọi thứ cần thiết thành MỘT khối văn bản
 * thuần. Người dùng chỉ cần bấm "Sao chép" rồi dán vào chat — không upload gì.
 *
 * Nội dung báo cáo được thiết kế để trả lời đúng câu hỏi: "vì sao agent không
 * chạm được vào CapCut?" — tách thành 5 nhóm:
 *   1. Quyền trợ năng (bật chưa, có điều khiển cử chỉ chưa, có đọc cửa sổ chưa)
 *   2. Khả năng chạm thật (chạm thử + mã lỗi hệ thống trả về)
 *   3. Khả năng chụp màn hình (vision có dùng được không)
 *   4. Cây giao diện đọc được (bao nhiêu cửa sổ, bao nhiêu phần tử, package nào)
 *   5. Model AI (có provider nào sẵn sàng, có vision không)
 */
object Diagnostics {

    /** Kết quả: văn bản thuần, không ký tự lạ, dán được vào bất kỳ đâu. */
    suspend fun report(context: Context, router: AiRouter, deep: Boolean = true): String {
        val sb = StringBuilder()
        fun line(s: String = "") = sb.append(s).append('\n')

        line("===== NANG AI EDITOR — TỰ KIỂM TRA =====")
        line("Lúc: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
        line("Máy: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        line("App: ${versionName(context)}")
        line()

        // ── 1. QUYỀN TRỢ NĂNG ────────────────────────────────────────
        line("--- 1. QUYỀN TRỢ NĂNG ---")
        val svc = CapCutAccessibilityService.instance
        val inSettings = CapCutAccessibilityService.enabledInSettings(context)
        line("Bật trong Cài đặt: ${yn(inSettings)}")
        line("Dịch vụ đang chạy: ${yn(svc != null)}")
        if (svc == null) {
            line(">> CHẶN: dịch vụ chưa chạy. Agent KHÔNG THỂ làm gì cả.")
            line(">> Vào Cài đặt > Trợ năng > NANG AI EDITOR > bật, rồi quay lại đây bấm Tự kiểm tra.")
        } else {
            line("Đọc nội dung cửa sổ: ${yn(svc.canRetrieveWindowContent())}")
            line("Điều khiển cử chỉ (chạm/vuốt): ${yn(svc.canPerformGestures())}")
            line("Trạng thái cử chỉ: ${svc.gestureStatus()}")
            line("Lỗi cử chỉ gần nhất: ${CapCutAccessibilityService.lastGestureError ?: "không có"}")
            line("Package đang hiện: ${svc.activePackage().ifBlank { "?" }}")
            line("Sự kiện gần nhất: ${ago(CapCutAccessibilityService.lastEventAt)}")
        }
        line()

        // ── 2. CHẠM THẬT ─────────────────────────────────────────────
        line("--- 2. CHẠM THẬT (self-test) ---")
        if (svc == null) {
            line("Bỏ qua: chưa có dịch vụ.")
        } else if (!deep) {
            line("Bỏ qua: chế độ nhanh.")
        } else {
            val (ok, msg) = svc.tapSelfTest()
            line("Kết quả: ${if (ok) "THÀNH CÔNG" else "THẤT BẠI"}")
            line("Chi tiết: $msg")
        }
        line()

        // ── 3. CHỤP MÀN HÌNH ─────────────────────────────────────────
        line("--- 3. CHỤP MÀN HÌNH (vision) ---")
        line("Android đủ mới (>= 11): ${yn(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)}")
        if (svc != null && deep && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val f = File(context.cacheDir, "diag_shot.jpg")
            val ok = runCatching { svc.screenshot(f) }.getOrDefault(false)
            val size = if (f.exists()) f.length() else 0L
            line("Chụp thử: ${if (ok && size > 1000) "THÀNH CÔNG ($size bytes)" else "THẤT BẠI (size=$size)"}")
            runCatching { f.delete() }
        }
        line()

        // ── 4. CÂY GIAO DIỆN ────────────────────────────────────────
        line("--- 4. CÂY GIAO DIỆN ĐỌC ĐƯỢC ---")
        if (svc == null) {
            line("Bỏ qua: chưa có dịch vụ.")
        } else {
            val snap = runCatching { ScreenReader.capture(svc) }.getOrNull()
            if (snap == null) {
                line(">> CHẶN: không đọc được màn hình (ScreenReader ném lỗi).")
            } else {
                line("Package: ${snap.packageName.ifBlank { "?" }}")
                line("Là CapCut: ${yn(CapCutAccessibilityService.isCapCutPackage(snap.packageName))}")
                line("Số cửa sổ: ${snap.windowCount}")
                line("Số phần tử: ${snap.elements.size}")
                line("Phần tử bấm được: ${snap.clickables().size}")
                line("Phần tử cuộn được: ${snap.scrollables().size}")
                line("Ô nhập đang focus: ${snap.focusedInput ?: "không có"}")
                line("Kích thước màn hình: ${snap.screenWidth}x${snap.screenHeight}")
                line("Dấu vân tay màn hình: ${snap.signature.take(120)}")
                // Màn hình CapCut mà bộ não cục bộ nhận ra — giúp đọc log là biết
                // ngay agent đang kẹt ở nhà CapCut, thư viện media hay trình dựng.
                // Chỉ in khi ĐANG ở CapCut: nếu in cả khi ở app của mình thì chữ
                // "tạo dự án mới" trong dòng mục tiêu sẽ gây báo nhầm.
                if (CapCutAccessibilityService.isCapCutPackage(snap.packageName)) {
                    line("Màn hình nhận ra: ${LocalBrain.screenKind(snap)}")
                }
                if (deep) {
                    line("-- 25 phần tử đầu --")
                    snap.elements.take(25).forEach { line("  ${it.render()}") }
                }
            }
        }
        line()

        // ── 5. MODEL AI ─────────────────────────────────────────────
        line("--- 5. MODEL AI ---")
        val avail = router.available()
        line("Provider sẵn sàng: ${avail.size}")
        if (avail.isEmpty()) {
            line(">> CHẶN: chưa có provider nào có API key. Agent sẽ chạy bằng bộ não cục bộ")
            line("   (vẫn bấm được nhưng không hiểu mục tiêu phức tạp).")
        }
        avail.forEach { p ->
            val caps = p.capabilities.joinToString(",")
            line("  • ${p.label} · model=${p.model} · vision=${yn(p.vision)} · caps=$caps")
            router.status(p.id)?.let { line("      lỗi gần nhất: $it") }
        }
        line("Có provider vision: ${yn(router.candidates(Capabilities.VISION).any { it.vision })}")
        line()
        line("===== HẾT =====")
        return sb.toString()
    }

    /** Bản ngắn, không chạm thử — dùng cho dòng trạng thái trên UI. */
    fun quickLine(context: Context, router: AiRouter): String {
        val svc = CapCutAccessibilityService.instance
        val a11y = when {
            svc == null && !CapCutAccessibilityService.enabledInSettings(context) -> "trợ năng TẮT"
            svc == null -> "trợ năng bật nhưng chưa chạy"
            else -> "trợ năng OK"
        }
        val gesture = if (svc?.canPerformGestures() == true) "chạm OK" else "chạm THIẾU QUYỀN"
        val model = "${router.available().size} model"
        return "$a11y · $gesture · $model"
    }

    private fun yn(b: Boolean) = if (b) "CÓ" else "KHÔNG"

    private fun ago(at: Long): String {
        if (at <= 0L) return "chưa nhận được sự kiện nào"
        val d = System.currentTimeMillis() - at
        return "${d / 1000}s trước"
    }

    private fun versionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")
}
