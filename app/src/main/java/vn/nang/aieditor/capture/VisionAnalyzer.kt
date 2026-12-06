package vn.nang.aieditor.capture

import android.util.Base64
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Capabilities
import java.io.File

/**
 * "AI nhìn màn hình": chụp frame hiện tại, gửi cho model vision và nhận mô tả + gợi ý bước tiếp theo.
 */
class VisionAnalyzer(private val router: AiRouter) {

    suspend fun analyze(screenshot: File, question: String): String {
        val base64 = Base64.encodeToString(screenshot.readBytes(), Base64.NO_WRAP)
        val prompt = buildString {
            appendLine("Bạn đang xem màn hình điện thoại Android của người dùng, có thể là CapCut.")
            appendLine("Câu hỏi: $question")
            appendLine("Hãy trả lời ngắn gọn bằng tiếng Việt:")
            appendLine("1) Màn hình đang ở đâu (app, màn hình nào).")
            appendLine("2) Các nút/ô quan trọng nhìn thấy.")
            appendLine("3) Bước tiếp theo nên bấm (nêu đúng chữ trên nút).")
        }
        return router.see(Capabilities.VISION, prompt, base64)
    }

    fun captureAvailable(): Boolean = ScreenCaptureService.instance != null
}
