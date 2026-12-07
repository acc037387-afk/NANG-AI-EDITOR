package vn.nang.aieditor.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.nang.aieditor.ai.AiMessage
import vn.nang.aieditor.ai.Capabilities
import vn.nang.aieditor.ai.HttpAiProvider
import vn.nang.aieditor.ai.MediaAsset
import vn.nang.aieditor.ai.ProviderConfig
import vn.nang.aieditor.capcut.CapCutAgent
import vn.nang.aieditor.capture.ScreenCaptureService
import vn.nang.aieditor.core.AppGraph
import vn.nang.aieditor.editor.EditPlan
import vn.nang.aieditor.editor.RenderResult
import vn.nang.aieditor.editor.RenderService
import java.io.File

data class UiMessage(
    val role: String,
    val text: String,
    val meta: String? = null,
    val isError: Boolean = false
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val graph = AppGraph

    var tab by mutableStateOf(Tab.CHAT)
    var busy by mutableStateOf(false)
    var status by mutableStateOf("Sẵn sàng")

    // Chat
    val chat = mutableStateListOf(
        UiMessage(
            "assistant",
            "Chào bạn, mình là NANG AI. Thêm API key ở tab AI Manager, chọn video ở Studio, rồi nói ví dụ: " +
                "\"Ghép 3 clip này thành video 30 giây, phụ đề tiếng Việt, nhạc nền nhẹ\"."
        )
    )
    var chatInput by mutableStateOf("")

    // AI Manager
    var providers by mutableStateOf(graph.settings.configuredProviders())
    var whisperKey by mutableStateOf(graph.settings.whisperKey)
    var whisperEndpoint by mutableStateOf(graph.settings.whisperEndpoint)
    var whisperModel by mutableStateOf(graph.settings.whisperModel)
    var defaultAspect by mutableStateOf(graph.settings.defaultAspect)
    var defaultResolution by mutableStateOf(graph.settings.defaultResolution)
    var encryptionOk by mutableStateOf(graph.settings.encryptionAvailable)
    var testResult by mutableStateOf<String?>(null)

    // Studio
    val media = mutableStateListOf<MediaAsset>().apply { addAll(graph.media.list()) }
    var instruction by mutableStateOf("")
    var plan by mutableStateOf<EditPlan?>(null)
    var planProvider by mutableStateOf<String?>(null)
    var progress by mutableStateOf(0f)
    var progressStage by mutableStateOf("")
    val renderLog = mutableStateListOf<String>()
    var result by mutableStateOf<RenderResult?>(null)
    var lastError by mutableStateOf<String?>(null)

    // CapCut
    var capcutLog = mutableStateListOf<CapCutAgent.StepResult>()
    var screenSummary by mutableStateOf("")
    var visionAnswer by mutableStateOf<String?>(null)
    var capcutPackage by mutableStateOf(graph.settings.capcutPackage)
    var requireConfirm by mutableStateOf(graph.settings.requireConfirmation)

    // Plugins
    var tools by mutableStateOf(graph.plugins.tools())
    var pluginProviders by mutableStateOf(graph.plugins.providers())
    var pluginJson by mutableStateOf(
        """
        {
          "type": "provider",
          "id": "my-proxy",
          "label": "Proxy nội bộ",
          "style": "openai",
          "baseUrl": "https://example.com/v1/chat/completions",
          "model": "gpt-4o-mini",
          "apiKey": "",
          "vision": false,
          "capabilities": ["chat", "plan"]
        }
        """.trimIndent()
    )
    var pluginMessage by mutableStateOf<String?>(null)

    fun refreshAll() {
        providers = graph.settings.configuredProviders()
        media.clear(); media.addAll(graph.media.list())
        tools = graph.plugins.tools()
        pluginProviders = graph.plugins.providers()
    }

    // ---------------- Chat ----------------
    fun sendChat() {
        val text = chatInput.trim()
        if (text.isEmpty() || busy) return
        chatInput = ""
        chat.add(UiMessage("user", text))
        busy = true
        status = "AI đang trả lời..."
        viewModelScope.launch {
            try {
                val history = chat.dropLast(1).takeLast(8).map {
                    AiMessage(if (it.role == "user") "user" else "assistant", it.text)
                }
                val (config, answer) = graph.planner.chat(history, CHAT_SYSTEM)
                chat.add(UiMessage("assistant", answer.trim(), config.label))
                status = "Trả lời bởi ${config.label}"
            } catch (e: Exception) {
                chat.add(UiMessage("assistant", e.message ?: "Lỗi không rõ", isError = true))
                status = "Lỗi"
            } finally {
                busy = false
            }
        }
    }

    // ---------------- AI Manager ----------------
    fun saveProvider(config: ProviderConfig, apiKey: String, model: String, endpoint: String, enabled: Boolean) {
        graph.settings.saveProvider(config.id, apiKey, model, endpoint, enabled)
        providers = graph.settings.configuredProviders()
        status = "Đã lưu ${config.label}"
    }

    fun saveWhisper() {
        graph.settings.whisperKey = whisperKey
        graph.settings.whisperEndpoint = whisperEndpoint
        graph.settings.whisperModel = whisperModel
        status = "Đã lưu cấu hình Whisper"
    }

    fun saveDefaults(aspect: String, resolution: String) {
        defaultAspect = aspect
        defaultResolution = resolution
        graph.settings.defaultAspect = aspect
        graph.settings.defaultResolution = resolution
    }

    fun testProviders() {
        busy = true
        testResult = null
        viewModelScope.launch {
            val report = StringBuilder()
            val list = graph.router.available()
            if (list.isEmpty()) {
                testResult = "Chưa có provider nào có API key."
                busy = false
                return@launch
            }
            list.forEach { config ->
                // Gọi TRỰC TIẾP provider đang test (không dùng fallback),
                // nếu không provider lỗi sẽ được provider khác trả lời hộ và báo "thành công" sai.
                val answer = runCatching {
                    HttpAiProvider(config)
                        .complete(listOf(AiMessage("user", "Trả lời đúng một từ: OK")), maxTokens = 20)
                }
                report.appendLine(
                    if (answer.isSuccess) "✅ ${config.label}: ${answer.getOrNull()?.take(40)}"
                    else "❌ ${config.label}: ${answer.exceptionOrNull()?.message?.take(120)}"
                )
            }
            testResult = report.toString().trim()
            busy = false
        }
    }

    // ---------------- Studio ----------------
    fun addMedia(uri: Uri) {
        viewModelScope.launch {
            status = "Đang nhập media..."
            val added = withContext(Dispatchers.IO) { graph.media.add(uri) }
            added.onSuccess {
                media.clear(); media.addAll(graph.media.list())
                status = "Đã thêm ${it.name}"
            }.onFailure {
                lastError = "Không thêm được media: ${it.message}"
                status = "Lỗi media"
            }
        }
    }

    fun removeMedia(asset: MediaAsset) {
        graph.media.remove(asset)
        media.clear(); media.addAll(graph.media.list())
    }

    fun makePlan() {
        val text = instruction.trim()
        if (text.isEmpty()) { lastError = "Hãy nhập yêu cầu dựng video"; return }
        if (busy) return
        busy = true
        lastError = null
        status = "AI đang lập kế hoạch..."
        viewModelScope.launch {
            try {
                val (config, newPlan) = graph.planner.plan(text, media.toList())
                plan = newPlan
                planProvider = config.label
                status = "Kế hoạch từ ${config.label}"
                if (newPlan.clips.isEmpty()) {
                    lastError = "Kế hoạch không có clip. Thêm video vào Studio rồi thử lại."
                }
            } catch (e: Exception) {
                lastError = e.message
                status = "Lỗi lập kế hoạch"
            } finally {
                busy = false
            }
        }
    }

    fun revisePlan() {
        val current = plan ?: return
        val text = instruction.trim()
        if (text.isEmpty() || busy) return
        busy = true
        viewModelScope.launch {
            try {
                val (config, revised) = graph.planner.revise(text, current, media.toList())
                plan = revised
                planProvider = config.label
                status = "Đã chỉnh kế hoạch"
            } catch (e: Exception) {
                lastError = e.message
            } finally {
                busy = false
            }
        }
    }

    fun render() {
        val current = plan ?: return
        if (busy) return
        if (media.isEmpty()) { lastError = "Chưa có media"; return }
        busy = true
        lastError = null
        result = null
        renderLog.clear()
        progress = 0f
        progressStage = "Bắt đầu"
        RenderService.start(getApplication())
        viewModelScope.launch {
            try {
                val paths = media.associate { it.uri to it.uri }
                val rendered = graph.pipeline.render(current, paths) { p ->
                    progress = p.fraction
                    progressStage = p.stage
                    p.log?.let { renderLog.add(it) }
                    RenderService.instance?.update(p.stage, p.fraction)
                }
                result = rendered
                status = "Xuất xong: ${rendered.videoFile.name}"
                rendered.warnings.forEach { renderLog.add("⚠ $it") }
            } catch (e: Exception) {
                lastError = e.message
                status = "Render thất bại"
                renderLog.add("✗ ${e.message}")
            } finally {
                busy = false
                RenderService.stop(getApplication())
            }
        }
    }

    // ---------------- CapCut ----------------
    fun refreshScreen() {
        screenSummary = graph.capcut.screenSummary()
    }

    /**
     * Chạy kịch bản CapCut và đẩy từng bước vào `capcutLog` NGAY khi xảy ra.
     * Trước đây log chỉ được thêm sau khi toàn bộ kịch bản kết thúc nên người
     * dùng thấy màn hình trống trong suốt quá trình chạy.
     */
    fun runCapCut() {
        val current = plan
        if (busy) return
        busy = true
        capcutLog.clear()
        status = "CapCut: đang chuẩn bị..."
        viewModelScope.launch {
            try {
                val results = graph.capcut.runPlan(
                    current ?: EditPlan(),
                    media.map { it.uri },
                    capcutPackage
                ) { step ->
                    capcutLog.add(step)
                    status = "CapCut: ${step.step}"
                }
                if (results.isEmpty()) {
                    capcutLog.add(CapCutAgent.StepResult("Kết thúc", false, "Không có bước nào được thực hiện"))
                }
                status = if (results.all { it.ok }) "CapCut: xong kịch bản" else "CapCut: cần xác nhận thêm"
            } catch (e: Exception) {
                capcutLog.add(CapCutAgent.StepResult("Lỗi", false, e.message ?: e.toString()))
                status = "CapCut: lỗi"
            } finally {
                busy = false
            }
        }
    }

    /** Chỉ mở CapCut + đọc màn hình, không bấm kịch bản. */
    fun launchCapCut() {
        if (busy) return
        busy = true
        capcutLog.clear()
        status = "CapCut: đang mở..."
        viewModelScope.launch {
            try {
                graph.capcut.openCapCutOnly(capcutPackage) { step ->
                    capcutLog.add(step)
                    status = "CapCut: ${step.step}"
                }
            } catch (e: Exception) {
                capcutLog.add(CapCutAgent.StepResult("Lỗi", false, e.message ?: e.toString()))
            } finally {
                busy = false
            }
        }
    }

    /** Đọc màn hình hiện tại và ghi kết quả vào nhật ký để người dùng thấy agent "nhìn" gì. */
    fun readScreen() {
        val step = graph.capcut.readScreen()
        capcutLog.add(step)
        screenSummary = step.detail
        status = if (step.ok) "Đã đọc màn hình" else "Không đọc được màn hình"
    }

    /** Liệt kê mọi app giống CapCut trên máy + khả năng mở/nhận video. */
    fun diagnoseCapCut() {
        capcutLog.clear()
        val detail = runCatching { graph.capcut.diagnose() }
            .getOrElse { "Lỗi chẩn đoán: ${it.message}" }
        capcutLog.add(CapCutAgent.StepResult("Chẩn đoán CapCut", true, detail))
        status = "Đã chẩn đoán CapCut"
    }

    fun openAccessibility() = graph.capcut.openAccessibilitySettings()

    /** Chờ service sẵn sàng, chụp màn hình rồi đưa cho AI. Có báo lỗi rõ ràng thay vì im lặng. */
    fun captureAndAnalyze() {
        if (busy) return
        busy = true
        status = "Đang chụp màn hình..."
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val deadline = System.currentTimeMillis() + 6000
                    while (System.currentTimeMillis() < deadline) {
                        val service = ScreenCaptureService.instance
                        if (service != null && service.isReady()) {
                            val shot = service.capture()
                            if (shot != null) return@withContext shot
                        }
                        kotlinx.coroutines.delay(250)
                    }
                    null
                }
                if (file == null) {
                    visionAnswer = "Không chụp được màn hình. Kiểm tra: (1) đã bấm Cho phép ở hộp thoại hệ thống, " +
                        "(2) notification \"NANG AI đang quan sát màn hình\" còn hiển thị, (3) thử tắt rồi bật lại."
                    status = "Chụp màn hình thất bại"
                } else {
                    visionAnswer = graph.vision.analyze(file, "Màn hình này đang ở đâu và tôi nên bấm gì tiếp theo?")
                    status = "AI đã phân tích màn hình"
                }
            } catch (e: Exception) {
                visionAnswer = "Lỗi: ${e.message}"
                status = "Lỗi phân tích"
            } finally {
                busy = false
            }
        }
    }

    fun analyzeScreen(screenshot: File) {
        busy = true
        viewModelScope.launch {
            try {
                visionAnswer = graph.vision.analyze(screenshot, "Màn hình này đang ở đâu và tôi nên bấm gì tiếp theo?")
                status = "AI đã phân tích màn hình"
            } catch (e: Exception) {
                visionAnswer = "Lỗi: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    fun saveCapCutSettings(pkg: String, confirm: Boolean) {
        capcutPackage = pkg
        requireConfirm = confirm
        graph.settings.capcutPackage = pkg
        graph.settings.requireConfirmation = confirm
        status = "Đã lưu cấu hình CapCut"
    }

    // ---------------- Plugins ----------------
    fun installPlugin() {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { graph.plugins.installProvider(pluginJson) }
            outcome.onSuccess {
                pluginMessage = "Đã thêm provider ${it.label}"
                refreshAll()
            }.onFailure { pluginMessage = "Lỗi: ${it.message}" }
        }
    }

    fun removePlugin(id: String) {
        graph.plugins.remove(id)
        refreshAll()
        pluginMessage = "Đã xoá $id"
    }

    fun installBinary(uri: Uri) {
        viewModelScope.launch {
            status = "Đang cài ffmpeg..."
            val outcome = withContext(Dispatchers.IO) { graph.plugins.installBinary(uri) }
            outcome.onSuccess {
                pluginMessage = "Đã cài ffmpeg: ${it.absolutePath}"
                refreshAll()
                status = "ffmpeg sẵn sàng"
            }.onFailure {
                pluginMessage = "Cài ffmpeg lỗi: ${it.message}"
                status = "Lỗi cài ffmpeg"
            }
        }
    }

    fun ffmpegVersion(): String = graph.ffmpeg.version() ?: "chưa cài"

    companion object {
        private val CHAT_SYSTEM = """
            Bạn là NANG AI, trợ lý dựng video trên Android. Trả lời tiếng Việt, ngắn gọn, thực tế.
            Bạn có thể: lập kế hoạch dựng (tab Studio), điều khiển CapCut qua trợ năng (tab CapCut),
            nhận dạng giọng nói bằng Whisper, cắt/ghép/thay nhạc bằng engine MediaMuxer,
            và dùng plugin ffmpeg cho phụ đề/hiệu ứng. Nếu người dùng muốn làm video, hãy hướng dẫn
            họ sang tab Studio và nêu rõ cần thêm clip gì.
        """.trimIndent()
    }
}

enum class Tab(val label: String) {
    CHAT("Chat"),
    AI("AI"),
    STUDIO("Studio"),
    CAPCUT("CapCut"),
    PLUGIN("Plugin")
}
