package vn.nang.aieditor.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import vn.nang.aieditor.agent.AgentMemory
import vn.nang.aieditor.agent.AgentOutcome
import vn.nang.aieditor.agent.AgentService
import vn.nang.aieditor.agent.Diagnostics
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
import vn.nang.aieditor.overlay.FloatingPanelService
import vn.nang.aieditor.style.StyleProfile
import vn.nang.aieditor.style.StyleStore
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

    // ── Điều khiển TỪNG BƯỚC + bảng nổi ──
    // Người dùng phản ánh "bấm Chạy trên CapCut rồi rất khó thao tác": kịch bản chạy
    // một mạch, CapCut chiếm màn hình, không còn nút nào để bấm. Ba biến dưới đây
    // nuôi giao diện điều khiển từng bước và bảng nổi.
    var stepByStep by mutableStateOf(graph.capcut.stepByStep)
    var floatingPanelOn by mutableStateOf(FloatingPanelService.running)
    var overlayAllowed by mutableStateOf(
        FloatingPanelService.canDraw(getApplication<Application>())
    )
    var dumpText by mutableStateOf<String?>(null)
    var manualBusy by mutableStateOf(false)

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
     * Chạm thử thật một lần và trả kết quả về UI.
     * Dùng GestureResultCallback nên phân biệt được "hệ thống đã chạy xong" với
     * "hệ thống huỷ — không có cú chạm nào".
     */
    fun testTap(onResult: (Boolean, String) -> Unit) {
        val svc = vn.nang.aieditor.capcut.CapCutAccessibilityService.instance
        if (svc == null) {
            onResult(false, "Chưa kết nối trợ năng — bật trợ năng rồi thử lại.")
            return
        }
        viewModelScope.launch {
            val (ok, msg) = runCatching { svc.tapSelfTest() }
                .getOrDefault(false to "Lỗi khi chạm thử: không rõ nguyên nhân")
            onResult(ok, msg)
        }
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
                if (current == null) {
                    capcutLog.add(
                        CapCutAgent.StepResult(
                            "Kịch bản AI", true,
                            "Chưa có kịch bản từ AI — dùng luồng mặc định (phụ đề + xuất). " +
                                "Nói yêu cầu trong tab Chat trước để có kịch bản chi tiết hơn."
                        )
                    )
                }
                if (results.isEmpty()) {
                    capcutLog.add(CapCutAgent.StepResult("Kết thúc", false, "Không có bước nào được thực hiện"))
                }
                val okN = results.count { it.ok }
                val failN = results.count { !it.ok }
                status = if (failN == 0) "CapCut: xong kịch bản ($okN bước)"
                else "CapCut: $okN đạt / $failN cần xử lý"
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

    // ---------------- HỌC NÚT CAPCUT (2.1.0) ----------------
    //
    // Người dùng: "vào được chỉnh sửa rồi nhưng lại không biết làm gì tiếp, cứ bị mắc
    // kẹt ở phần phụ đề… phải tạo cho nó học các nút, học chỉnh sửa trên capcut".
    //
    // Hai đường học:
    //  1. Dựng sẵn: Purpose (từ điển mục đích) + CapCutSkills (quy trình phụ đề/xuất/nhạc…).
    //  2. Người dùng dạy: bật "Chế độ học" → tự bấm nút trong CapCut → app ghi lại.

    var learnMode by mutableStateOf(false)
        private set

    var knowledgeCount by mutableStateOf(0)
        private set

    var knowledgeText by mutableStateOf("")
        private set

    val learnedTaps = mutableStateListOf<String>()

    fun refreshKnowledge() {
        knowledgeCount = runCatching { graph.capcut.knowledgeSize() }.getOrDefault(0)
        knowledgeText = runCatching { graph.capcut.knowledgeSummary() }.getOrDefault("")
        val taps = runCatching { graph.capcut.learnedTaps() }.getOrDefault(emptyList())
        learnedTaps.clear()
        taps.takeLast(8).reversed().forEach { t ->
            val arrow = if (t.nextScreenKey != null) " → màn hình khác" else ""
            learnedTaps.add("\"${t.label}\"  (${t.purpose})$arrow")
        }
        learnMode = runCatching { graph.capcut.isLearnMode() }.getOrDefault(false)
    }

    fun toggleLearnMode(on: Boolean) {
        val ok = runCatching { graph.capcut.setLearnMode(on) }.getOrDefault(false)
        learnMode = on && ok
        status = when {
            !ok -> "Chưa bật trợ năng — không học được"
            on -> "Chế độ học BẬT: mở CapCut và bấm nút như bình thường"
            else -> "Đã tắt chế độ học"
        }
        refreshKnowledge()
    }

    fun clearKnowledge() {
        runCatching { graph.capcut.clearKnowledge() }
        refreshKnowledge()
        status = "Đã xoá kho nút"
    }

    fun copyKnowledge() {
        val json = runCatching { graph.capcut.knowledgeJson() }.getOrDefault("")
        runCatching {
            val cm = getApplication<Application>()
                .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("capcut_knowledge", json))
        }
        status = "Đã sao chép kho nút"
    }

    /**
     * Chạy trực tiếp một kỹ năng (auto_captions / export / add_music / trim / ratio / effects).
     * Đây là nút "Chạy phụ đề" — không cần kịch bản AI, không cần CapCut biết trước.
     */
    fun runSkill(skillId: String) {
        if (busy) return
        busy = true
        capcutLog.clear()
        status = "CapCut: chạy kỹ năng $skillId..."
        viewModelScope.launch {
            try {
                val results = graph.capcut.runSkillNow(skillId) { step ->
                    capcutLog.add(step)
                    status = "CapCut: ${step.step}"
                }
                val okN = results.count { it.ok }
                val failN = results.count { !it.ok }
                status = if (failN == 0) "CapCut: xong ($okN bước)"
                else "CapCut: $okN đạt / $failN cần xử lý"
            } catch (e: Exception) {
                capcutLog.add(CapCutAgent.StepResult("Lỗi", false, e.message ?: e.toString()))
                status = "CapCut: lỗi"
            } finally {
                busy = false
                refreshKnowledge()
            }
        }
    }

    /**
     * Tự kiểm tra toàn bộ chuỗi "trợ năng + chia sẻ màn hình" và ghi từng mắt xích
     * vào nhật ký. Mục đích: người dùng thấy CHÍNH XÁC cái gì hỏng thay vì
     * "mọi thứ đều không hoạt động".
     */
    fun selfTest() {
        capcutLog.clear()
        val ctx: android.content.Context = getApplication()
        val pkgName = ctx.packageName

        // 1) Trợ năng đã bật trong Cài đặt chưa?
        val enabledInSettings = runCatching {
            vn.nang.aieditor.capcut.CapCutAccessibilityService.enabledInSettings(ctx)
        }.getOrDefault(false)
        capcutLog.add(
            CapCutAgent.StepResult(
                "1. Trợ năng trong Cài đặt",
                enabledInSettings,
                if (enabledInSettings) "Đã bật trong Cài đặt → Trợ năng"
                else "CHƯA bật. Bấm \"Bật trợ năng\" rồi gạt công tắc NANG AI EDITOR."
            )
        )

        // 2) Hệ thống đã bind được service chưa? (đây là chỗ exported=false từng làm hỏng)
        val service = vn.nang.aieditor.capcut.CapCutAccessibilityService.instance
        capcutLog.add(
            CapCutAgent.StepResult(
                "2. Service trợ năng đã kết nối",
                service != null,
                if (service != null) "onServiceConnected() đã chạy — hệ thống bind thành công"
                else "Chưa bind. Nếu mục 1 = Đã bật mà mục này = ✗: tắt công tắc, bật lại, " +
                    "hoặc khởi động lại máy. Trên Android 13+ bản cài ngoài Store cần " +
                    "App info → ⋮ → \"Cho phép cài đặt bị hạn chế\" trước khi bật."
            )
        )

        // 3) Đọc được cây giao diện không?
        val root = service?.root()
        val activePkg = service?.activePackage().orEmpty()
        capcutLog.add(
            CapCutAgent.StepResult(
                "3. Đọc cây giao diện",
                root != null,
                if (root != null) "rootInActiveWindow OK • package đang hiển thị: ${activePkg.ifBlank { "?" }}"
                else "rootInActiveWindow = null. Thường do: chưa bật trợ năng, hoặc màn hình " +
                    "đang ở app chặn đọc nội dung (bàn phím, màn hình khóa)."
            )
        )

        // 4) Quyền thông báo (bắt buộc để foreground service hiện thông báo trên Android 13+)
        val notifOk = if (android.os.Build.VERSION.SDK_INT >= 33) {
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true
        capcutLog.add(
            CapCutAgent.StepResult(
                "4. Quyền thông báo",
                notifOk,
                if (notifOk) "Đã cấp — service quan sát màn hình sẽ hiện thông báo"
                else "CHƯA cấp. Android 13+ sẽ chặn thông báo của foreground service. " +
                    "Vào Cài đặt → Ứng dụng → NANG AI EDITOR → Thông báo → Cho phép."
            )
        )

        // 5) Service chia sẻ màn hình
        val cap = ScreenCaptureService.instance
        val ready = cap?.isReady() == true
        val lastErr = ScreenCaptureService.lastError
        capcutLog.add(
            CapCutAgent.StepResult(
                "5. Service chia sẻ màn hình",
                ready,
                when {
                    ready -> "VirtualDisplay + ImageReader đang chạy, sẵn sàng chụp"
                    lastErr != null -> "Lỗi: $lastErr"
                    cap == null -> "Chưa chạy. Bấm \"AI nhìn màn hình\" và chọn \"Bắt đầu chia sẻ\" " +
                        "trong hộp thoại hệ thống."
                    else -> "Service đã tạo nhưng chưa có frame (đang chờ VirtualDisplay)."
                }
            )
        )

        // 6) Thử chụp thật
        val shot = if (ready) runCatching { cap?.capture(2500) }.getOrNull() else null
        capcutLog.add(
            CapCutAgent.StepResult(
                "6. Chụp thử một khung hình",
                shot != null,
                when {
                    shot != null -> "Chụp thành công: ${shot.name} (${shot.length() / 1024} KB)"
                    lastErr != null -> "Thất bại: $lastErr"
                    else -> "Bỏ qua vì mục 5 chưa sẵn sàng."
                }
            )
        )

        // 7) AI đã cấu hình chưa (vision cần ít nhất 1 provider có ảnh)
        val providers = runCatching { graph.settings.configuredProviders() }.getOrDefault(emptyList())
        val withKey = providers.filter { it.apiKey.isNotBlank() }
        capcutLog.add(
            CapCutAgent.StepResult(
                "7. Nhà cung cấp AI",
                withKey.isNotEmpty(),
                if (withKey.isEmpty()) "Chưa có API key nào. Vào tab AI để thêm."
                else "Đang có ${withKey.size} key: " + withKey.joinToString { it.id }
            )
        )

        // 8) Quyền thao tác cử chỉ — điều kiện sống còn để bấm được CapCut.
        val gestureOk = service?.canPerformGestures() == true
        capcutLog.add(
            CapCutAgent.StepResult(
                "8. Quyền thao tác cử chỉ",
                gestureOk,
                when {
                    service == null -> "Bỏ qua vì mục 2 chưa kết nối."
                    gestureOk -> "dispatchGesture() sẵn sàng — app có thể chạm vào CapCut ✓"
                    else -> "BỊ CHẶN: dịch vụ thiếu CAPABILITY_CAN_PERFORM_GESTURES. " +
                        "Đây chính là lý do app không tự chỉnh sửa được. Cài bản 1.2.6 trở lên " +
                        "(đã khai báo canPerformGestures=\"true\"), rồi tắt/bật lại trợ năng."
                }
            )
        )

        // 9) Có thấy nút bấm được không (bằng chứng trợ năng đọc được UI tương tác).
        val labels = runCatching { service?.clickableLabels(40) }.getOrNull().orEmpty()
        capcutLog.add(
            CapCutAgent.StepResult(
                "9. Nút bấm đọc được",
                labels.isNotEmpty(),
                if (labels.isEmpty()) "Không thấy node bấm được nào. Mở CapCut rồi chạy lại mục này " +
                    "để kiểm tra trên giao diện thật."
                else "Thấy ${labels.size} nhãn bấm được: " + labels.take(8).joinToString(" | ")
            )
        )

        // 10) CHẠM THỬ THẬT — mục quyết định: hệ thống có thực sự thực thi cử chỉ không?
        //     dispatchGesture() trả true chỉ là "đã nhận lệnh"; nếu hệ thống huỷ thì onCancelled
        //     chạy và KHÔNG có cú chạm nào. Mục này chờ onCompleted thật rồi mới báo đạt.
        val probeIndex = capcutLog.size
        capcutLog.add(
            CapCutAgent.StepResult(
                "10. Chạm thử màn hình (thật)",
                false,
                if (service == null) "Bỏ qua vì mục 2 chưa kết nối."
                else "Đang gửi một cử chỉ chạm thật và chờ hệ thống xác nhận..."
            )
        )
        status = "Tự kiểm tra: đang chạm thử màn hình..."
        viewModelScope.launch {
            val result = if (service != null) {
                runCatching { service.tapSelfTest() }
                    .getOrDefault(false to "Lỗi khi chạm thử: không rõ nguyên nhân")
            } else false to "Bỏ qua vì mục 2 chưa kết nối."
            if (probeIndex < capcutLog.size) {
                capcutLog[probeIndex] =
                    CapCutAgent.StepResult("10. Chạm thử màn hình (thật)", result.first, result.second)
            }
            val failed = capcutLog.count { !it.ok }
            status = if (failed == 0) "Tự kiểm tra: TẤT CẢ ĐỀU ĐẠT — app chạm được màn hình ✓"
            else "Tự kiểm tra: $failed mục cần sửa (xem nhật ký)"
        }
    }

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
                    val why = ScreenCaptureService.lastError
                    visionAnswer = if (why != null) {
                        "Không chụp được màn hình.\nLý do hệ thống: $why\n" +
                            "Gợi ý: bấm lại nút và chọn \"Bắt đầu chia sẻ\" ở hộp thoại; đảm bảo màn hình đang bật."
                    } else {
                        "Không chụp được màn hình. Kiểm tra: (1) đã bấm Cho phép ở hộp thoại hệ thống, " +
                            "(2) thông báo \"NANG AI đang quan sát màn hình\" còn hiển thị, (3) thử tắt rồi bật lại."
                    }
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

    // ─────────────── ĐIỀU KHIỂN TỪNG BƯỚC ───────────────

    /** Bật/tắt chế độ dừng sau mỗi hành động. */
    fun setStepMode(on: Boolean) {
        stepByStep = on
        graph.capcut.stepByStep = on
        status = if (on) "Từng bước: BẬT — kịch bản sẽ dừng chờ bạn"
        else "Từng bước: TẮT — kịch bản chạy liền"
        if (on) capcutLog.add(
            CapCutAgent.StepResult(
                "Chế độ Từng bước", true,
                "Kịch bản sẽ dừng sau mỗi hành động. Bấm \"Bước tiếp\" để đi tiếp, " +
                    "hoặc \"Dừng\" để huỷ. Bật bảng nổi để bấm ngay trên màn hình CapCut."
            )
        )
    }

    /** Nhả cổng chờ — cho kịch bản đi tiếp một bước. */
    fun continueStep() {
        graph.capcut.continueNow()
        status = "Đã cho kịch bản đi tiếp"
        capcutLog.add(CapCutAgent.StepResult("Bước tiếp", true, "Người dùng xác nhận đi tiếp"))
    }

    /** Huỷ kịch bản đang chạy. */
    fun stopRun() {
        graph.capcut.cancelRun()
        status = "Đã yêu cầu dừng kịch bản"
        capcutLog.add(CapCutAgent.StepResult("Dừng", true, "Người dùng yêu cầu dừng kịch bản"))
    }

    // ─────────────── BẢNG NỔI ───────────────

    fun refreshOverlayState() {
        overlayAllowed = FloatingPanelService.canDraw(getApplication<Application>())
        // Chỉ NÂNG lên true khi service thật sự sống. Không hạ xuống false ở đây:
        // ngay sau khi bấm bật, service cần vài trăm ms để onCreate(), nếu hạ ngay
        // thì công tắc sẽ nhảy về TẮT rồi bật lại (nhấp nháy).
        if (FloatingPanelService.running) floatingPanelOn = true
    }

    /** Xin quyền "Hiển thị trên ứng dụng khác". */
    fun requestOverlayPermission() {
        val ctx = getApplication<Application>()
        if (FloatingPanelService.canDraw(ctx)) {
            overlayAllowed = true
            status = "Đã có quyền vẽ trên app khác"
        } else {
            FloatingPanelService.requestPermission(ctx)
            status = "Hãy bật \"Hiển thị trên ứng dụng khác\" cho NANG AI EDITOR"
        }
    }

    /** Bật/tắt bảng nổi điều khiển. */
    fun toggleFloatingPanel() {
        val ctx = getApplication<Application>()
        if (FloatingPanelService.running) {
            FloatingPanelService.stop(ctx)
            floatingPanelOn = false
            status = "Đã tắt bảng nổi"
            return
        }
        if (!FloatingPanelService.canDraw(ctx)) {
            overlayAllowed = false
            status = "Cần quyền \"Hiển thị trên ứng dụng khác\" trước khi bật bảng nổi"
            FloatingPanelService.requestPermission(ctx)
            return
        }
        FloatingPanelService.start(ctx)
        floatingPanelOn = true
        status = "Đã bật bảng nổi — mở CapCut để thấy bảng điều khiển"
    }

    // ─────────────── CHẨN ĐOÁN / THAO TÁC TAY ───────────────

    /** Đổ cây giao diện MỌI cửa sổ — thấy được cả PopupWindow/Dialog của CapCut. */
    fun dumpAllWindows() {
        val dump = runCatching { graph.capcut.dumpAllWindows() }
            .getOrElse { "Lỗi dump: ${it.message}" }
        dumpText = dump
        capcutLog.add(
            CapCutAgent.StepResult(
                "Dump mọi cửa sổ", true,
                "${dump.length} ký tự. ${dump.lines().size} dòng."
            )
        )
        status = "Đã dump ${dump.lines().size} dòng giao diện"
    }

    /** Chạm theo tỉ lệ màn hình (0f..1f) — dùng khi CapCut có vùng không có node. */
    fun manualTap(fx: Float, fy: Float) {
        if (manualBusy) return
        manualBusy = true
        viewModelScope.launch {
            try {
                val r = graph.capcut.tapFraction(fx, fy)
                capcutLog.add(r)
                status = if (r.ok) "Đã chạm (${(fx * 100).toInt()}%, ${(fy * 100).toInt()}%)"
                else "Chạm thất bại: ${r.detail}"
            } finally {
                manualBusy = false
            }
        }
    }

    /** Vuốt theo tỉ lệ màn hình. */
    fun manualSwipe(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        if (manualBusy) return
        manualBusy = true
        viewModelScope.launch {
            try {
                val r = graph.capcut.swipeFraction(fromX, fromY, toX, toY)
                capcutLog.add(r)
                status = if (r.ok) "Đã vuốt" else "Vuốt thất bại: ${r.detail}"
            } finally {
                manualBusy = false
            }
        }
    }

    /** Cuộn ngang thanh công cụ CapCut (Cắt / Văn bản / Phụ đề / Hiệu ứng ...). */
    fun manualScrollToolbar(forward: Boolean = true) {
        if (manualBusy) return
        manualBusy = true
        viewModelScope.launch {
            try {
                val r = graph.capcut.scrollToolbar(forward)
                capcutLog.add(r)
                status = if (r.ok) "Đã cuộn thanh công cụ" else "Không cuộn được"
            } finally {
                manualBusy = false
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

    // ─────────────── XUẤT / NHẬP CẤU HÌNH ───────────────
    //
    // Bản 1.3.1 buộc phải GỠ bản cũ một lần vì chữ ký APK khác nhau.
    // Gỡ app = mất API key. Hai hàm này copy cấu hình ra clipboard trước khi gỡ,
    // rồi dán lại sau khi cài bản mới.

    /** Copy toàn bộ cấu hình (API key, model, endpoint, tuỳ chọn) ra clipboard. */
    fun exportSettingsToClipboard() {
        val ctx = getApplication<Application>()
        val json = runCatching { graph.settings.exportJson() }
            .getOrElse {
                status = "Xuất cấu hình lỗi: ${it.message}"
                return
            }
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("NANG AI EDITOR — cấu hình", json))
        status = "Đã copy cấu hình vào clipboard (${json.length} ký tự) — dán vào ghi chú để giữ lại"
        capcutLog.add(
            CapCutAgent.StepResult(
                "Xuất cấu hình", true,
                "Đã copy ${json.length} ký tự vào clipboard. Dán vào ứng dụng ghi chú " +
                    "TRƯỚC KHI gỡ app, sau đó dán lại vào ô nhập khi cài bản mới."
            )
        )
    }

    /** Dán cấu hình từ clipboard vào app. */
    fun importSettingsFromClipboard() {
        val ctx = getApplication<Application>()
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        if (text.isBlank()) {
            status = "Clipboard trống — hãy copy cấu hình trước"
            return
        }
        runCatching { graph.settings.importJson(text) }
            .onSuccess { n ->
                providers = graph.settings.configuredProviders()
                whisperKey = graph.settings.whisperKey
                whisperEndpoint = graph.settings.whisperEndpoint
                whisperModel = graph.settings.whisperModel
                defaultAspect = graph.settings.defaultAspect
                defaultResolution = graph.settings.defaultResolution
                capcutPackage = graph.settings.capcutPackage
                requireConfirm = graph.settings.requireConfirmation
                status = "Đã nhập cấu hình: $n provider"
                capcutLog.add(
                    CapCutAgent.StepResult(
                        "Nhập cấu hình", true,
                        "Đã áp dụng cấu hình cho $n provider + Whisper + tuỳ chọn CapCut."
                    )
                )
            }
            .onFailure {
                status = "Nhập cấu hình lỗi: ${it.message}"
                capcutLog.add(
                    CapCutAgent.StepResult("Nhập cấu hình", false, it.message ?: "JSON không hợp lệ")
                )
            }
    }

    // ---------------- DIRECTOR (2.0.0) ----------------
    // Toàn bộ nhánh này là câu trả lời cho "app đang không hoạt động": nó KHÔNG cần
    // CapCut, KHÔNG cần ffmpeg, KHÔNG cần mạng. Chọn footage → (tuỳ chọn) chọn video
    // mẫu để học phong cách → bấm Dựng. Việc dựng do bộ dựng native trong app làm.

    /** Phong cách đã học, nạp lại từ đĩa mỗi lần mở app. */
    var styleProfile by mutableStateOf(StyleStore.load(app))

    /** Video mẫu người dùng chọn để NANG "xem" và bắt chước. */
    val samples = mutableStateListOf<MediaAsset>()

    /** Nhạc nền (tuỳ chọn). */
    var musicAsset by mutableStateOf<MediaAsset?>(null)

    var directorInstruction by mutableStateOf("")
    var directorNote by mutableStateOf<String?>(null)
    var directorUsedAi by mutableStateOf(false)
    val directorLog = mutableStateListOf<String>()

    /** Đang ở bước nào của quy trình học phong cách / dựng. */
    var directorStage by mutableStateOf("")

    fun addSample(uri: Uri) {
        viewModelScope.launch {
            status = "Đang nhập video mẫu…"
            val added = withContext(Dispatchers.IO) { graph.media.add(uri) }
            added.onSuccess {
                samples.add(it)
                media.clear(); media.addAll(graph.media.list())
                status = "Đã thêm mẫu ${it.name}"
            }.onFailure {
                lastError = "Không thêm được video mẫu: ${it.message}"
                status = "Lỗi video mẫu"
            }
        }
    }

    fun removeSample(asset: MediaAsset) {
        samples.remove(asset)
    }

    fun addMusic(uri: Uri) {
        viewModelScope.launch {
            status = "Đang nhập nhạc…"
            val added = withContext(Dispatchers.IO) { graph.media.add(uri) }
            added.onSuccess {
                musicAsset = it
                status = "Nhạc nền: ${it.name}"
            }.onFailure {
                lastError = "Không thêm được nhạc: ${it.message}"
            }
        }
    }

    /**
     * HỌC PHONG CÁCH từ các video mẫu.
     *
     * Hai lớp: đo nhịp cắt bằng so sánh khung hình (không cần mạng, luôn chạy được), rồi
     * nếu có provider nhìn được ảnh thì gửi ảnh ghép cho model đọc thêm bố cục / chữ.
     * Kết quả lưu xuống đĩa nên lần sau mở app vẫn còn.
     */
    fun learnStyle() {
        if (busy) return
        if (samples.isEmpty()) {
            lastError = "Hãy chọn ít nhất một video mẫu ở mục “Video mẫu”."
            return
        }
        busy = true
        lastError = null
        directorLog.clear()
        directorStage = "Đang đo nhịp cắt…"
        status = "Đang học phong cách…"
        viewModelScope.launch {
            try {
                val learned = graph.styleLearner.learn(samples.map { it.uri }) { f, stage ->
                    directorStage = stage
                    progress = f
                }
                styleProfile = learned
                StyleStore.save(getApplication(), learned)
                directorLog.add("✅ Học xong từ ${learned.samples} mẫu")
                directorLog.add("   nhịp cắt ${"%.1f".format(learned.cutRhythmSec)}s ± ${"%.1f".format(learned.cutVarianceSec)}s")
                directorLog.add("   hook ${"%.1f".format(learned.hookSec)}s · chữ ${learned.overlayFontSize}px · ${learned.overlayAnimation}")
                if (learned.notes.isNotEmpty()) directorLog.add("   " + learned.notes.joinToString(" · "))
                status = "Đã học phong cách"
                directorStage = ""
            } catch (e: Exception) {
                lastError = e.message
                status = "Học phong cách thất bại"
                directorLog.add("✗ ${e.message}")
            } finally {
                busy = false
                progress = 0f
            }
        }
    }

    fun resetStyle() {
        StyleStore.clear(getApplication())
        styleProfile = null
        directorLog.add("Đã xoá phong cách đã học — dùng mặc định.")
    }

    /**
     * DỰNG VIDEO — đường chạy được cả khi không có CapCut, không có ffmpeg, không có mạng.
     *
     * @param thenRender true thì dựng luôn sau khi lập kế hoạch (một nút bấm là ra file).
     */
    fun direct(thenRender: Boolean = true) {
        if (busy) return
        if (media.isEmpty()) {
            lastError = "Chưa có footage. Thêm video ở mục “Footage” trước."
            return
        }
        busy = true
        lastError = null
        directorLog.clear()
        result = null
        progress = 0f
        val style = styleProfile ?: StyleProfile.default()
        val text = directorInstruction.trim().ifEmpty {
            "Dựng video ngắn dọc 9:16 từ footage này, nhịp nhanh, có hook và phụ đề tiếng Việt."
        }
        status = "NANG đang đạo diễn…"
        directorStage = "Lập kế hoạch"
        viewModelScope.launch {
            try {
                val dr = graph.director.direct(
                    instruction = text,
                    assets = media.toList(),
                    style = style,
                    musicPath = musicAsset?.uri
                ) { f, stage ->
                    progress = f * 0.25f
                    directorStage = stage
                }
                plan = dr.plan
                directorUsedAi = dr.usedAi
                directorNote = dr.note
                planProvider = if (dr.usedAi) "AI" else "NANG offline"
                directorLog.add(if (dr.usedAi) "🧠 Kế hoạch do AI đạo diễn" else "⚙️ Kế hoạch do NANG tự tính (không cần mạng)")
                directorLog.add("   ${dr.plan.clips.size} cảnh · ${dr.plan.overlays.size} lớp chữ · ${dr.plan.aspectRatio}")
                if (dr.note.isNotBlank()) directorLog.add("   ${dr.note}")

                if (!thenRender) {
                    status = "Đã có kế hoạch — bấm Dựng để xuất file"
                    directorStage = ""
                    return@launch
                }

                directorStage = "Dựng hình"
                val paths = media.associate { it.uri to it.uri }
                val rendered = graph.pipeline.render(dr.plan, paths) { p ->
                    progress = 0.25f + p.fraction * 0.75f
                    directorStage = p.stage
                    p.log?.let { directorLog.add(it) }
                    RenderService.instance?.update(p.stage, p.fraction)
                }
                result = rendered
                rendered.warnings.forEach { directorLog.add("⚠ $it") }
                directorLog.add("🎬 Xong: ${rendered.videoFile.name}")
                status = "Xuất xong: ${rendered.videoFile.name}"
                directorStage = ""
            } catch (e: Exception) {
                lastError = e.message
                status = "Dựng thất bại"
                directorLog.add("✗ ${e.message}")
                directorStage = ""
            } finally {
                busy = false
            }
        }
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

    // ── CHẾ ĐỘ TỰ HÀNH (v1.4.0) ──
    // Người dùng yêu cầu: "nó phải tự làm, tự ứng biến trong app CapCut chứ không phải
    // theo trình tự luật lệ; phải có sự thích ứng và tự làm".
    // Vì vậy đây KHÔNG phải một kịch bản cố định: mỗi bước agent tự đọc màn hình,
    // tự nghĩ ra một hành động, tự bấm, rồi tự kiểm tra màn hình có đổi hay không
    // để đổi chiến thuật. Mục tiêu do người dùng viết bằng lời.
    var agentGoal by mutableStateOf(
        "Mở CapCut, tạo dự án mới với video đã chọn, rồi dựng một bản nháp hoàn chỉnh"
    )
    var agentRunning by mutableStateOf(false)
    var agentStatus by mutableStateOf("")
    var agentVision by mutableStateOf(true)
    var agentStepMode by mutableStateOf(false)
    var agentOutcome by mutableStateOf<String?>(null)
    val agentLog = mutableStateListOf<String>()

    fun toggleAgentVision(on: Boolean) {
        agentVision = on
        graph.agent.useVision = on
        status = if (on) "Tự hành: có nhìn màn hình" else "Tự hành: chỉ đọc cây giao diện"
    }

    fun toggleAgentStepMode(on: Boolean) {
        agentStepMode = on
        graph.agent.stepByStep = on
        status = if (on) "Tự hành: dừng chờ sau mỗi bước" else "Tự hành: chạy liền"
    }

    fun agentContinue() {
        graph.agent.continueNow()
        status = "Tự hành: cho chạy tiếp"
    }

    fun stopAutonomous() {
        graph.agent.stop()
        agentRunning = false
        agentStatus = "Đã dừng theo yêu cầu"
        status = "Đã dừng tự hành"
    }

    fun clearAgentMemory() {
        AgentMemory.load(getApplication()).forget()
        agentLog.clear()
        agentOutcome = null
        status = "Đã xoá trí nhớ của agent"
    }

    // ── TỰ KIỂM TRA + XUẤT NHẬT KÝ DẠNG CHỮ (v1.4.2) ──────────────
    // Người dùng báo không gửi được file. Vì vậy mọi thứ cần chẩn đoán đều
    // được gom thành VĂN BẢN: sao chép vào clipboard để dán thẳng vào chat,
    // hoặc chia sẻ qua Zalo/Telegram/Ghi chú — không cần upload tệp nào.
    var agentDiag by mutableStateOf("")
    var agentDiagBusy by mutableStateOf(false)

    fun runDiagnostics() {
        if (agentDiagBusy) return
        agentDiagBusy = true
        status = "Đang tự kiểm tra…"
        viewModelScope.launch {
            val text = runCatching {
                Diagnostics.report(getApplication(), graph.router, deep = true)
            }.getOrElse { "Lỗi khi tự kiểm tra: ${it.message}" }
            agentDiag = text
            agentDiagBusy = false
            status = "Đã tự kiểm tra xong — bấm Sao chép rồi dán vào chat"
        }
    }

    /** Toàn bộ nội dung sẽ được sao chép/chia sẻ: chẩn đoán + nhật ký suy nghĩ. */
    private fun buildReportText(): String {
        val sb = StringBuilder()
        sb.append(agentDiag.ifBlank { Diagnostics.quickLine(getApplication(), graph.router) })
        sb.append('\n')
        sb.append("===== NHẬT KÝ TỰ HÀNH (${agentLog.size} dòng) =====\n")
        if (agentLog.isEmpty()) sb.append("(chưa có dòng nào — hãy bấm 'Để AI tự làm' trước)\n")
        agentLog.forEach { sb.append(it).append('\n') }
        agentOutcome?.let { sb.append("KẾT QUẢ: ").append(it).append('\n') }
        return sb.toString()
    }

    fun copyAgentLog() {
        val text = buildReportText()
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("NANG AI log", text))
        status = "Đã sao chép ${text.length} ký tự — dán vào chat cho tôi"
    }

    fun shareAgentLog() {
        val text = buildReportText()
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "NANG AI EDITOR — nhật ký")
            putExtra(android.content.Intent.EXTRA_TEXT, text)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            getApplication<Application>().startActivity(
                android.content.Intent.createChooser(intent, "Gửi nhật ký qua…")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { status = "Không mở được chia sẻ: ${it.message}" }
    }

    fun runAutonomous() {
        val goal = agentGoal.trim()
        if (goal.length < 4) {
            status = "Hãy viết mục tiêu rõ hơn (ít nhất 4 ký tự)"
            return
        }
        if (agentRunning) {
            status = "Đang có một phiên tự hành chạy rồi"
            return
        }
        agentLog.clear()
        agentOutcome = null
        agentRunning = true
        graph.agent.useVision = agentVision
        graph.agent.stepByStep = agentStepMode
        status = "Đang tự hành…"
        capcutLog.clear()
        // Giữ tiến trình sống khi CapCut chiếm màn hình (Xiaomi/OPPO hay giết app nền).
        AgentService.start(getApplication())
        graph.agentScope.launch {
            val outcome = runCatching {
                graph.agent.run(goal, maxSteps = 30) { line ->
                    agentLog.add(line)
                    agentStatus = line
                    if (agentLog.size > 300) agentLog.removeAt(0)
                }
            }.getOrElse {
                AgentOutcome(
                    ok = false,
                    summary = "Lỗi: ${it.message}",
                    steps = emptyList(),
                    reason = it.message ?: "exception"
                )
            }
            agentRunning = false
            val head = if (outcome.ok) "[OK]" else "[X]"
            val line = "$head ${outcome.summary} · ${outcome.steps.size} bước"
            agentOutcome = line
            agentLog.add(line)
            agentStatus = outcome.summary
            status = outcome.summary
            capcutLog.clear()
            outcome.steps.forEach { s ->
                capcutLog.add(
                    CapCutAgent.StepResult(
                        s.action,
                        s.screenChanged,
                        "${s.thought.take(80)} → ${s.result.take(80)}"
                    )
                )
            }
            AgentService.stop(getApplication())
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
    DIRECTOR("Director"),
    STUDIO("Studio"),
    CAPCUT("CapCut"),
    PLUGIN("Plugin")
}
