package vn.nang.aieditor.editor

import vn.nang.aieditor.ai.AiMessage
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Capabilities
import vn.nang.aieditor.ai.MediaAsset
import vn.nang.aieditor.style.StyleProfile
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class DirectorResult(
    val plan: EditPlan,
    val usedAi: Boolean,
    val note: String
)

/**
 * "Đạo diễn": biến footage thật + phong cách đã học + yêu cầu tiếng Việt thành [EditPlan].
 *
 * Có hai đường, và đường thứ hai là điểm quan trọng nhất của bản 2.0.0:
 *
 * - **Có AI**: gửi model mô tả phong cách + danh sách media, nhận JSON kế hoạch.
 * - **Không có AI / mất mạng / hết hạn mức**: tự dựng kế hoạch bằng số đo thật
 *   (nhịp cắt, độ dài, hook, overlay). Trước đây không có đường này nên app "không hoạt động"
 *   ngay khi chưa nhập API key.
 */
class Director(private val router: AiRouter) {

    suspend fun direct(
        instruction: String,
        assets: List<MediaAsset>,
        style: StyleProfile,
        musicPath: String? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): DirectorResult {
        require(assets.isNotEmpty()) { "Chưa có footage nào. Hãy thêm video vào thư viện trước." }

        onProgress(0.1f, "Chuẩn bị kế hoạch")
        val offline = offlinePlan(instruction, assets, style, musicPath)

        if (router.available().isEmpty()) {
            onProgress(1f, "Dựng kế hoạch offline")
            return DirectorResult(
                plan = offline,
                usedAi = false,
                note = "Chưa có API key nên NANG tự dựng theo số đo của video mẫu (không cần mạng)."
            )
        }

        onProgress(0.3f, "Hỏi AI đạo diễn")
        val aiPlan = runCatching { askModel(instruction, assets, style, musicPath) }.getOrNull()
        if (aiPlan == null) {
            onProgress(1f, "AI lỗi – dùng kế hoạch offline")
            return DirectorResult(
                plan = offline,
                usedAi = false,
                note = "Không gọi được model nên NANG dùng kế hoạch tự dựng (vẫn dựng được video)."
            )
        }
        onProgress(0.8f, "Kiểm tra kế hoạch")
        val merged = harmonize(aiPlan, offline, assets, style, musicPath)
        onProgress(1f, "Xong kế hoạch")
        return DirectorResult(plan = merged, usedAi = true, note = "AI đạo diễn đã lên kế hoạch theo phong cách đã học.")
    }

    // ------------------------------------------------------------------ AI path

    private suspend fun askModel(
        instruction: String,
        assets: List<MediaAsset>,
        style: StyleProfile,
        musicPath: String?
    ): EditPlan {
        val user = buildString {
            appendLine("PHONG CÁCH CẦN BẮT CHƯỚC (đo từ video mẫu của người dùng):")
            appendLine(style.describe())
            appendLine()
            appendLine("FOOTAGE THẬT (chỉ dùng đúng uri này):")
            assets.forEach { appendLine(it.describe()) }
            if (musicPath != null) {
                appendLine()
                appendLine("NHẠC NỀN CÓ SẴN: $musicPath")
            }
            appendLine()
            appendLine("YÊU CẦU CỦA NGƯỜI DÙNG:")
            appendLine(instruction.ifBlank { "Dựng video ngắn theo đúng phong cách trên." })
        }
        val raw = router.ask(
            capability = Capabilities.PLAN,
            messages = listOf(AiMessage("user", user)),
            system = SYSTEM_PROMPT,
            jsonMode = true
        )
        return EditPlan.fromJson(raw)
    }

    // ------------------------------------------------------------------ offline path

    /**
     * Dựng kế hoạch bằng số đo. Không gọi mạng, không random bừa:
     * nhịp cắt lấy từ [StyleProfile], độ dài lấy từ file thật, chữ lấy từ yêu cầu người dùng.
     */
    fun offlinePlan(
        instruction: String,
        assets: List<MediaAsset>,
        style: StyleProfile,
        musicPath: String?
    ): EditPlan {
        val rhythm = style.cutRhythmSec.coerceIn(0.5f, 8f)
        val rhythmMs = (rhythm * 1000).toLong()
        val targetTotal = min(assets.sumOf { it.durationMs }, MAX_TOTAL_MS)

        // Chia số cảnh cho từng footage theo tỉ lệ độ dài, mỗi footage ít nhất 1 cảnh.
        val shots = ArrayList<ClipPlan>()
        var remaining = targetTotal
        assets.forEachIndexed { index, asset ->
            if (remaining <= 300) return@forEachIndexed
            val isLast = index == assets.lastIndex
            val share = if (isLast) remaining else (targetTotal * asset.durationMs / assets.sumOf { it.durationMs }.coerceAtLeast(1))
            val count = max(1, (share / rhythmMs).toInt())
            val usable = min(asset.durationMs, share)
            val per = (usable / count).coerceAtLeast(300)

            for (i in 0 until count) {
                val start = (i * per).coerceAtMost((asset.durationMs - 300).coerceAtLeast(0))
                val end = (start + per).coerceAtMost(asset.durationMs)
                if (end - start < 250) continue
                shots.add(
                    ClipPlan(
                        source = asset.uri,
                        startMs = start,
                        endMs = end,
                        transition = style.transition,
                        speed = if (rhythm < 1.2f) 1.05f else 1f,
                        volume = style.originalVolume,
                        note = "Cảnh ${shots.size + 1} từ ${asset.name}"
                    )
                )
            }
            remaining -= share
        }

        if (shots.isEmpty()) {
            // Footage quá ngắn: vẫn tạo một cảnh để render không chết.
            val first = assets.first()
            shots.add(ClipPlan(source = first.uri, startMs = 0, endMs = min(first.durationMs, 3000), note = "Cảnh duy nhất"))
        }

        val timeline = ArrayList<Pair<Long, Long>>()
        var cursor = 0L
        shots.forEach { clip ->
            val len = ((clip.endMs ?: 0) - (clip.startMs ?: 0)).coerceAtLeast(200)
            timeline.add(cursor to cursor + len)
            cursor += len
        }
        val totalMs = cursor

        val overlays = buildOverlays(instruction, style, timeline, totalMs)

        return EditPlan(
            title = titleFrom(instruction, style),
            summary = "Dựng theo phong cách '${style.name}': nhịp ${"%.1f".format(rhythm)}s/cảnh, " +
                "${shots.size} cảnh, ${overlays.size} lớp chữ.",
            aspectRatio = style.aspectRatio,
            resolution = "1080p",
            fps = style.fps,
            clips = shots,
            audio = AudioPlan(
                backgroundMusic = musicPath,
                musicVolume = style.musicVolume,
                duckMusic = true,
                muteOriginal = false
            ),
            subtitles = SubtitlePlan(
                enabled = style.subtitleStyle != "none",
                language = "vi",
                burnIn = style.subtitleStyle == "bold_center",
                style = SubtitleStyle(
                    fontSize = 18,
                    bold = true,
                    position = if (style.subtitleStyle == "bottom_bar") "bottom" else "center"
                )
            ),
            effects = when (style.colorGrade) {
                "warm" -> listOf(EffectPlan("warm", 0.4f))
                "cool" -> listOf(EffectPlan("cool", 0.4f))
                "punchy" -> listOf(EffectPlan("contrast", 0.5f))
                else -> emptyList()
            },
            overlays = overlays,
            notes = listOf(
                "Nhịp cắt ${"%.1f".format(rhythm)}s · dao động ±${"%.1f".format(style.cutVarianceSec)}s",
                "Hook ${style.hookSec.toInt()}s đầu kiểu ${style.hookStyle}",
                if (musicPath != null) "Nhạc nền ${(style.musicVolume * 100).toInt()}%" else "Chưa chọn nhạc nền"
            )
        )
    }

    private fun buildOverlays(
        instruction: String,
        style: StyleProfile,
        timeline: List<Pair<Long, Long>>,
        totalMs: Long
    ): List<OverlayPlan> {
        val phrases = instruction
            .split(Regex("[.,;!?\\n·|]+"))
            .map { it.trim() }
            .filter { it.length in 3..70 }

        val overlays = ArrayList<OverlayPlan>()

        // 1) Hook: chữ to giữa khung ngay giây đầu — thứ giữ người xem ở 3 giây quyết định.
        val hookText = (phrases.firstOrNull() ?: "XEM HẾT NHÉ").uppercase().take(48)
        val hookEnd = min((style.hookSec * 1000).toLong(), totalMs).coerceAtLeast(900)
        overlays.add(
            OverlayPlan(
                text = hookText,
                startMs = 0,
                endMs = hookEnd,
                position = "center",
                fontSize = max(style.overlayFontSize, 64),
                color = style.overlayColor,
                outlineColor = style.overlayOutline,
                bold = true,
                boxColor = null,
                animation = style.overlayAnimation
            )
        )

        // 2) Caption rải đều: mật độ lấy từ phong cách (số lớp chữ / 10 giây).
        if (style.overlayDensity > 0.05f && phrases.size > 1) {
            val wanted = max(1, (style.overlayDensity * totalMs / 10_000f).roundToInt())
            val step = max(1, timeline.size / wanted)
            var p = 1
            var i = step
            while (i < timeline.size && overlays.size < 10) {
                val (start, end) = timeline[i]
                val text = phrases[p % phrases.size]
                val dur = min(end - start, 2200L).coerceAtLeast(700L)
                overlays.add(
                    OverlayPlan(
                        text = text,
                        startMs = start,
                        endMs = start + dur,
                        position = style.overlayPosition,
                        fontSize = style.overlayFontSize,
                        color = style.overlayColor,
                        outlineColor = style.overlayOutline,
                        bold = true,
                        animation = style.overlayAnimation
                    )
                )
                p++
                i += step
            }
        }
        return overlays
    }

    private fun titleFrom(instruction: String, style: StyleProfile): String {
        val first = instruction.split(Regex("[.,;!?\\n]")).firstOrNull()?.trim().orEmpty()
        return when {
            first.length in 4..48 -> first
            style.name.isNotBlank() -> style.name
            else -> "Video NANG"
        }
    }

    // ------------------------------------------------------------------ harmonize

    /**
     * Kế hoạch AI có thể bịa uri, bỏ quên overlay hoặc đặt nhạc sai. Hàm này chỉnh lại
     * theo dữ liệu thật: uri phải tồn tại, không có overlay thì lấy của bản offline,
     * âm lượng nhạc theo phong cách.
     */
    private fun harmonize(
        ai: EditPlan,
        offline: EditPlan,
        assets: List<MediaAsset>,
        style: StyleProfile,
        musicPath: String?
    ): EditPlan {
        val validClips = ai.clips.filter { clip ->
            assets.any { it.uri == clip.source || it.uri.endsWith(clip.source) || clip.source.endsWith(it.uri) }
        }
        val clips = if (validClips.isEmpty()) offline.clips else validClips
        val overlays = if (ai.overlays.isEmpty()) offline.overlays else ai.overlays
        return ai.copy(
            clips = clips,
            overlays = overlays,
            audio = ai.audio.copy(
                backgroundMusic = musicPath ?: ai.audio.backgroundMusic,
                musicVolume = if (ai.audio.musicVolume <= 0f) style.musicVolume else ai.audio.musicVolume
            ),
            aspectRatio = if (ai.aspectRatio.isBlank()) style.aspectRatio else ai.aspectRatio,
            notes = (ai.notes + offline.notes).distinct().take(12)
        )
    }

    companion object {
        private const val MAX_TOTAL_MS = 60_000L

        private val SYSTEM_PROMPT = """
Bạn là đạo diễn video ngắn chuyên nghiệp cho TikTok/Reels/Shorts, nói tiếng Việt.
Nhiệm vụ: từ FOOTAGE THẬT và PHONG CÁCH đã đo, lập kế hoạch dựng video.

QUY TẮC BẮT BUỘC:
1. Chỉ dùng đúng uri trong danh sách footage. Không bịa đường dẫn.
2. start_ms/end_ms phải nằm trong thời lượng thật của file và end_ms > start_ms.
3. Nhịp cắt phải bám đúng "Nhịp cắt" trong phong cách (mỗi cảnh dài xấp xỉ như vậy).
4. Luôn có ít nhất một overlay ở 0..hook để giữ người xem 3 giây đầu.
5. Chữ overlay ngắn (≤ 40 ký tự), viết như người thật, không sáo rỗng.
6. Trả về DUY NHẤT JSON, không markdown, không giải thích.

LƯỢC ĐỒ JSON:
{
  "title": "tên video ngắn gọn",
  "summary": "một câu mô tả",
  "aspect_ratio": "9:16",
  "resolution": "1080p",
  "fps": 30,
  "clips": [
    {"source":"uri","start_ms":0,"end_ms":2200,"transition":"cut","speed":1.0,"volume":1.0,"note":""}
  ],
  "audio": {"background_music":"uri hoặc null","music_volume":0.28,"mute_original":false},
  "subtitles": {"enabled":true,"language":"vi","burn_in":true,
    "style":{"font_size":18,"primary_color":"#FFFFFF","outline_color":"#000000","bold":true,"position":"center"}},
  "overlays": [
    {"text":"HOOK","start_ms":0,"end_ms":3000,"position":"center","font_size":64,
     "color":"#FFFFFF","outline_color":"#000000","bold":true,"animation":"pop"}
  ],
  "effects": [],
  "notes": ["lý do chọn nhịp này"]
}
""".trimIndent()
    }
}
