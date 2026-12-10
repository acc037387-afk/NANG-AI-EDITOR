package vn.nang.aieditor.core

import android.content.Context
import vn.nang.aieditor.agent.AutonomousAgent
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Planner
import vn.nang.aieditor.ai.WhisperClient
import vn.nang.aieditor.capcut.CapCutAgent
import vn.nang.aieditor.capture.VisionAnalyzer
import vn.nang.aieditor.editor.FfmpegBridge
import vn.nang.aieditor.editor.NativeVideoEngine
import vn.nang.aieditor.editor.RenderPipeline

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
            pipeline = RenderPipeline(app, engine, ffmpeg, whisper)
            capcut = CapCutAgent(app, router)
            vision = VisionAnalyzer(router)
            agent = AutonomousAgent(app, router)
            initialized = true
        }
    }
}
