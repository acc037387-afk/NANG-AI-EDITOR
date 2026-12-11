package vn.nang.aieditor.style

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * "Phong cách" của một video mẫu — đúng thứ con AI trong video TikTok học được.
 *
 * Đây là dữ liệu thuần, không phụ thuộc Android, nên đo được, lưu được, gộp được
 * nhiều video mẫu và test được bằng JUnit.
 */
data class StyleProfile(
    val name: String = "Phong cách NANG",
    /** Độ dài trung bình một cảnh (giây). Nhịp cắt là thứ quyết định "cảm giác" video. */
    val cutRhythmSec: Float = 2.2f,
    /** Độ lệch chuẩn của nhịp cắt — càng lớn càng "nhảy" cảnh. */
    val cutVarianceSec: Float = 0.7f,
    /** Giây đầu cần hook. */
    val hookSec: Float = 3f,
    /** Kiểu hook: text | question | zoom | none. */
    val hookStyle: String = "text",
    /** Số overlay trên 10 giây. */
    val overlayDensity: Float = 0.8f,
    val overlayPosition: String = "center",
    val overlayFontSize: Int = 60,
    val overlayColor: String = "#FFFFFF",
    val overlayOutline: String = "#000000",
    val overlayAnimation: String = "pop",
    /** Kiểu phụ đề: bold_center | bottom_bar | none. */
    val subtitleStyle: String = "bold_center",
    val musicVolume: Float = 0.28f,
    val originalVolume: Float = 1f,
    /** cut | fade | zoom. */
    val transition: String = "cut",
    /** none | warm | cool | punchy. */
    val colorGrade: String = "none",
    val aspectRatio: String = "9:16",
    val fps: Int = 30,
    val notes: List<String> = emptyList(),
    /** Số video mẫu đã dùng để học. */
    val samples: Int = 0
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("cut_rhythm_sec", cutRhythmSec.toDouble())
        put("cut_variance_sec", cutVarianceSec.toDouble())
        put("hook_sec", hookSec.toDouble())
        put("hook_style", hookStyle)
        put("overlay_density", overlayDensity.toDouble())
        put("overlay_position", overlayPosition)
        put("overlay_font_size", overlayFontSize)
        put("overlay_color", overlayColor)
        put("overlay_outline", overlayOutline)
        put("overlay_animation", overlayAnimation)
        put("subtitle_style", subtitleStyle)
        put("music_volume", musicVolume.toDouble())
        put("original_volume", originalVolume.toDouble())
        put("transition", transition)
        put("color_grade", colorGrade)
        put("aspect_ratio", aspectRatio)
        put("fps", fps)
        put("notes", JSONArray(notes))
        put("samples", samples)
    }

    /** Mô tả ngắn để nhét vào prompt của model. */
    fun describe(): String = buildString {
        appendLine("- Nhịp cắt: trung bình ${"%.1f".format(cutRhythmSec)}s/cảnh (dao động ±${"%.1f".format(cutVarianceSec)}s)")
        appendLine("- Hook: ${hookSec.toInt()}s đầu, kiểu $hookStyle")
        appendLine("- Overlay: $overlayDensity cái/10s, vị trí $overlayPosition, cỡ $overlayFontSize, màu $overlayColor, hiệu ứng $overlayAnimation")
        appendLine("- Phụ đề: $subtitleStyle")
        appendLine("- Âm thanh: nhạc ${(musicVolume * 100).toInt()}%, tiếng gốc ${(originalVolume * 100).toInt()}%")
        appendLine("- Chuyển cảnh: $transition · Màu: $colorGrade · Khung: $aspectRatio · ${fps}fps")
    }

    /**
     * Gộp nhiều mẫu. Mẫu mới có `weight` = số video đóng góp, nên học 3 video
     * sẽ ổn định hơn học 1 video.
     */
    fun merge(other: StyleProfile, weight: Float = 1f): StyleProfile {
        val w = weight.coerceIn(0.05f, 20f)
        val mine = samples.coerceAtLeast(1).toFloat()
        val total = mine + w
        fun blend(a: Float, b: Float) = (a * mine + b * w) / total
        return copy(
            name = if (other.samples > samples) other.name else name,
            cutRhythmSec = blend(cutRhythmSec, other.cutRhythmSec).coerceIn(0.4f, 12f),
            cutVarianceSec = blend(cutVarianceSec, other.cutVarianceSec).coerceIn(0f, 6f),
            hookSec = blend(hookSec, other.hookSec).coerceIn(1f, 8f),
            hookStyle = if (other.samples >= samples) other.hookStyle else hookStyle,
            overlayDensity = blend(overlayDensity, other.overlayDensity).coerceIn(0f, 5f),
            overlayPosition = if (other.samples >= samples) other.overlayPosition else overlayPosition,
            overlayFontSize = blend(overlayFontSize.toFloat(), other.overlayFontSize.toFloat()).toInt().coerceIn(20, 140),
            overlayColor = if (other.samples >= samples) other.overlayColor else overlayColor,
            overlayOutline = if (other.samples >= samples) other.overlayOutline else overlayOutline,
            overlayAnimation = if (other.samples >= samples) other.overlayAnimation else overlayAnimation,
            subtitleStyle = if (other.samples >= samples) other.subtitleStyle else subtitleStyle,
            musicVolume = blend(musicVolume, other.musicVolume).coerceIn(0f, 1f),
            originalVolume = blend(originalVolume, other.originalVolume).coerceIn(0f, 1f),
            transition = if (other.samples >= samples) other.transition else transition,
            colorGrade = if (other.samples >= samples) other.colorGrade else colorGrade,
            aspectRatio = if (other.samples >= samples) other.aspectRatio else aspectRatio,
            fps = if (other.samples >= samples) other.fps else fps,
            notes = (notes + other.notes).distinct().take(12),
            samples = samples + other.samples.coerceAtLeast(1)
        )
    }

    companion object {
        fun default() = StyleProfile()

        /**
         * Đọc phong cách từ phản hồi model.
         *
         * SỬA 2.0.0: bản đầu gọi thẳng `JSONObject(raw)`, nên chỉ cần model bọc JSON trong
         * ```json … ``` hoặc nói thêm một câu là ném JSONException và toàn bộ phần học
         * phong cách hỏng. Giờ luôn bóc JSON ra trước.
         */
        fun fromJson(raw: String): StyleProfile {
            val json = JSONObject(extractJson(raw))
            return fromJson(json)
        }

        fun fromJson(json: JSONObject): StyleProfile {
            fun f(key: String, def: Float) =
                if (json.has(key) && !json.isNull(key)) json.optDouble(key, def.toDouble()).toFloat() else def
            val notesJson = json.optJSONArray("notes") ?: JSONArray()
            return StyleProfile(
                name = json.optString("name", "Phong cách NANG"),
                cutRhythmSec = f("cut_rhythm_sec", 2.2f).coerceIn(0.4f, 12f),
                cutVarianceSec = f("cut_variance_sec", 0.7f).coerceIn(0f, 6f),
                hookSec = f("hook_sec", 3f).coerceIn(1f, 8f),
                hookStyle = json.optString("hook_style", "text"),
                overlayDensity = f("overlay_density", 0.8f).coerceIn(0f, 5f),
                overlayPosition = json.optString("overlay_position", "center"),
                overlayFontSize = json.optInt("overlay_font_size", 60).coerceIn(20, 140),
                overlayColor = json.optString("overlay_color", "#FFFFFF"),
                overlayOutline = json.optString("overlay_outline", "#000000"),
                overlayAnimation = json.optString("overlay_animation", "pop"),
                subtitleStyle = json.optString("subtitle_style", "bold_center"),
                musicVolume = f("music_volume", 0.28f).coerceIn(0f, 1f),
                originalVolume = f("original_volume", 1f).coerceIn(0f, 1f),
                transition = json.optString("transition", "cut"),
                colorGrade = json.optString("color_grade", "none"),
                aspectRatio = json.optString("aspect_ratio", "9:16"),
                fps = json.optInt("fps", 30).coerceIn(24, 60),
                notes = (0 until notesJson.length()).map { notesJson.optString(it) },
                samples = json.optInt("samples", 0)
            )
        }

        /** Tìm object JSON trong phản hồi model (hay bọc ```json). */
        fun extractJson(raw: String): String {
            val fence = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(raw)
            val candidate = fence?.groupValues?.get(1)?.trim() ?: raw.trim()
            val start = candidate.indexOf('{')
            val end = candidate.lastIndexOf('}')
            require(start >= 0 && end > start) { "Không tìm thấy JSON trong phản hồi" }
            return candidate.substring(start, end + 1)
        }
    }
}

/** Lưu phong cách đã học vào bộ nhớ app để lần sau mở lên vẫn còn. */
object StyleStore {

    private fun file(context: Context) = File(context.filesDir, "style_profile.json")

    fun load(context: Context): StyleProfile? = runCatching {
        val f = file(context)
        if (!f.exists()) null else StyleProfile.fromJson(f.readText())
    }.getOrNull()

    fun save(context: Context, profile: StyleProfile): Boolean = runCatching {
        file(context).writeText(profile.toJson().toString(2))
        true
    }.getOrDefault(false)

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
