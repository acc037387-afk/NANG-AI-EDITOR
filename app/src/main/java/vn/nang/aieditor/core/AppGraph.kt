package vn.nang.aieditor.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import vn.nang.aieditor.agent.AutonomousAgent
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Planner
import vn.nang.aieditor.ai.WhisperClient
import vn.nang.aieditor.capcut.CapCutAgent
import vn.nang.aieditor.capture.VisionAnalyzer
import vn.nang.aieditor.editor.Director
import vn.nang.aieditor.editor.FfmpegBridge
import vn.nang.aieditor.editor.NativeVideoEngine
import vn.nang.aieditor.editor.RenderPipeline
import vn.nang.aieditor.editor.VideoCompositor
import vn.nang.aieditor.style.StyleLearner

/**
 * Đồ thị phụ thuộc tối giản, không cần DI framework.
 */
object AppGraph {

    lateinit var settings: SettingsStore
        private set
    lateinit var plugins: PluginManager
        private set
    lateinit var media: MediaLibrary
        private set
    lateinit var router: AiRouter
        private set
    lateinit var planner: Planner
        private set
    lateinit var whisper: WhisperClient
        private set
    lateinit var engine: NativeVideoEngine
        private set
    lateinit var ffmpeg: FfmpegBridge
        private set
    lateinit var pipeline: RenderPipeline
        private set
    lateinit var capcut: CapCutAgent
        private set
    lateinit var vision: VisionAnalyzer
        private set
    lateinit var agent: AutonomousAgent
        private set
    lateinit var compositor: VideoCompositor
        private set
    lateinit var styleLearner: StyleLearner
        private set
    lateinit var director: Director
        private set

    /**
     * Scope cấp ỨNG DỤNG cho vòng lặp tự hành.
     *
     * Không dùng `viewModelScope` vì scope đó gắn với Activity: khi agent mở CapCut,
     * Activity bị huỷ (bộ nhớ thấp, xoay máy, người dùng thoát) là coroutine chết
     * giữa chừng và agent im luôn. Scope này sống bằng tiến trình, nên vòng lặp chỉ
     * dừng khi người dùng bấm Dừng hoặc tiến trình bị hệ thống giết (đã có
     * AgentService giữ foreground để giảm khả năng đó).
     */
    val agentScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            settings = SettingsStore(app)
            plugins = PluginManager(app)
            media = MediaLibrary(app)
            router = AiRouter { settings.configuredProviders() + plugins.providers() }
            planner = Planner(router)
            whisper = WhisperClient(
                endpointProvider = { settings.whisperEndpoint },
                keyProvider = { settings.whisperKey },
                modelProvider = { settings.whisperModel }
            )
            engine = NativeVideoEngine()
            ffmpeg = FfmpegBridge(plugins.binDirectory())
            compositor = VideoCompositor()
            pipeline = RenderPipeline(app, engine, ffmpeg, whisper, compositor)
            styleLearner = StyleLearner(router)
            director = Director(router)
            capcut = CapCutAgent(app, router)
            vision = VisionAnalyzer(router)
            agent = AutonomousAgent(app, router)
            initialized = true
        }
    }
}
