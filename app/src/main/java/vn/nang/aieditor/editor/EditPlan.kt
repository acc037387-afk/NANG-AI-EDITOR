package vn.nang.aieditor.editor

import org.json.JSONArray
import org.json.JSONObject

data class ClipPlan(
    val source: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val transition: String = "none",
    val speed: Float = 1f,
    val volume: Float = 1f,
    val note: String = ""
) {
    val durationMs: Long? get() = if (startMs != null && endMs != null) (endMs - startMs).coerceAtLeast(0) else null
}

data class AudioPlan(
    val backgroundMusic: String? = null,
    val musicVolume: Float = 0.25f,
    val voiceover: String? = null,
    val duckMusic: Boolean = true,
    val muteOriginal: Boolean = false
)

data class SubtitleStyle(
    val fontName: String = "Sans",
    val fontSize: Int = 18,
    val primaryColor: String = "#FFFFFF",
    val outlineColor: String = "#000000",
    val bold: Boolean = true,
    val position: String = "bottom"
)

data class SubtitlePlan(
    val enabled: Boolean = false,
    val language: String = "vi",
    val style: SubtitleStyle = SubtitleStyle(),
    val burnIn: Boolean = false
)

data class EffectPlan(val type: String, val intensity: Float = 0.5f)

/**
 * Chữ / nhãn dán lên hình — thứ làm nên "chất" của video ngắn: hook 3 giây đầu,
 * caption giữa khung, CTA cuối clip. Trước 2.0.0 app không có khái niệm này nên
 * không thể dựng được video giống video mẫu.
 */
data class OverlayPlan(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val position: String = "center",
    val fontSize: Int = 56,
    val color: String = "#FFFFFF",
    val outlineColor: String = "#000000",
    val bold: Boolean = true,
    val boxColor: String? = null,
    val animation: String = "fade"
)

data class CapCutPlan(
    val template: String? = null,
    val steps: List<String> = emptyList(),
    val autoExport: Boolean = false
)

data class EditPlan(
    val title: String = "Video mới",
    val summary: String = "",
    val aspectRatio: String = "9:16",
    val resolution: String = "1080p",
    val fps: Int = 30,
    val clips: List<ClipPlan> = emptyList(),
    val audio: AudioPlan = AudioPlan(),
    val subtitles: SubtitlePlan = SubtitlePlan(),
    val effects: List<EffectPlan> = emptyList(),
    val overlays: List<OverlayPlan> = emptyList(),
    val capcut: CapCutPlan = CapCutPlan(),
    val notes: List<String> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("summary", summary)
        put("aspect_ratio", aspectRatio)
        put("resolution", resolution)
        put("fps", fps)
        put("clips", JSONArray().apply {
            clips.forEach { c ->
                put(JSONObject().apply {
                    put("source", c.source)
                    c.startMs?.let { put("start_ms", it) }
                    c.endMs?.let { put("end_ms", it) }
                    put("transition", c.transition)
                    put("speed", c.speed.toDouble())
                    put("volume", c.volume.toDouble())
                    put("note", c.note)
                })
            }
        })
        put("audio", JSONObject().apply {
            audio.backgroundMusic?.let { put("background_music", it) }
            put("music_volume", audio.musicVolume.toDouble())
            audio.voiceover?.let { put("voiceover", it) }
            put("duck_music", audio.duckMusic)
            put("mute_original", audio.muteOriginal)
        })
        put("subtitles", JSONObject().apply {
            put("enabled", subtitles.enabled)
            put("language", subtitles.language)
            put("burn_in", subtitles.burnIn)
            put("style", JSONObject().apply {
                put("font_name", subtitles.style.fontName)
                put("font_size", subtitles.style.fontSize)
                put("primary_color", subtitles.style.primaryColor)
                put("outline_color", subtitles.style.outlineColor)
                put("bold", subtitles.style.bold)
                put("position", subtitles.style.position)
            })
        })
        put("effects", JSONArray().apply {
            effects.forEach { put(JSONObject().put("type", it.type).put("intensity", it.intensity.toDouble())) }
        })
        put("overlays", JSONArray().apply {
            overlays.forEach { o ->
                put(JSONObject().apply {
                    put("text", o.text)
                    put("start_ms", o.startMs)
                    put("end_ms", o.endMs)
                    put("position", o.position)
                    put("font_size", o.fontSize)
                    put("color", o.color)
                    put("outline_color", o.outlineColor)
                    put("bold", o.bold)
                    o.boxColor?.let { put("box_color", it) }
                    put("animation", o.animation)
                })
            }
        })
        put("capcut", JSONObject().apply {
            capcut.template?.let { put("template", it) }
            put("steps", JSONArray(capcut.steps))
            put("auto_export", capcut.autoExport)
        })
        put("notes", JSONArray(notes))
    }

    companion object {
        private fun JSONObject.num(key: String, def: Float): Float =
            if (has(key) && !isNull(key)) optDouble(key, def.toDouble()).toFloat() else def

        fun fromJson(raw: String): EditPlan {
            val text = extractJsonObject(raw)
            val json = JSONObject(text)
            val clipsJson = json.optJSONArray("clips") ?: JSONArray()
            val clips = (0 until clipsJson.length()).mapNotNull { i ->
                val o = clipsJson.optJSONObject(i) ?: return@mapNotNull null
                val src = o.optString("source").ifBlank { return@mapNotNull null }
                ClipPlan(
                    source = src,
                    startMs = if (o.has("start_ms") && !o.isNull("start_ms")) o.optLong("start_ms") else null,
                    endMs = if (o.has("end_ms") && !o.isNull("end_ms")) o.optLong("end_ms") else null,
                    transition = o.optString("transition", "none"),
                    speed = o.num("speed", 1f).coerceIn(0.25f, 4f),
                    volume = o.num("volume", 1f).coerceIn(0f, 2f),
                    note = o.optString("note", "")
                )
            }
            val audioJson = json.optJSONObject("audio")
            val audio = AudioPlan(
                backgroundMusic = audioJson?.optString("background_music")?.takeIf { it.isNotBlank() && it != "null" },
                musicVolume = audioJson?.num("music_volume", 0.25f)?.coerceIn(0f, 1f) ?: 0.25f,
                voiceover = audioJson?.optString("voiceover")?.takeIf { it.isNotBlank() && it != "null" },
                duckMusic = audioJson?.optBoolean("duck_music", true) ?: true,
                muteOriginal = audioJson?.optBoolean("mute_original", false) ?: false
            )
            val subJson = json.optJSONObject("subtitles")
            val styleJson = subJson?.optJSONObject("style")
            val subtitles = SubtitlePlan(
                enabled = subJson?.optBoolean("enabled", false) ?: false,
                language = subJson?.optString("language", "vi") ?: "vi",
                burnIn = subJson?.optBoolean("burn_in", false) ?: false,
                style = SubtitleStyle(
                    fontName = styleJson?.optString("font_name", "Sans") ?: "Sans",
                    fontSize = (styleJson?.optInt("font_size", 18) ?: 18).coerceIn(10, 48),
                    primaryColor = styleJson?.optString("primary_color", "#FFFFFF") ?: "#FFFFFF",
                    outlineColor = styleJson?.optString("outline_color", "#000000") ?: "#000000",
                    bold = styleJson?.optBoolean("bold", true) ?: true,
                    position = styleJson?.optString("position", "bottom") ?: "bottom"
                )
            )
            val effectsJson = json.optJSONArray("effects") ?: JSONArray()
            val effects = (0 until effectsJson.length()).mapNotNull { i ->
                val o = effectsJson.optJSONObject(i) ?: return@mapNotNull null
                val type = o.optString("type").ifBlank { return@mapNotNull null }
                EffectPlan(type, o.num("intensity", 0.5f).coerceIn(0f, 1f))
            }
            val overlaysJson = json.optJSONArray("overlays") ?: JSONArray()
            val overlays = (0 until overlaysJson.length()).mapNotNull { i ->
                val o = overlaysJson.optJSONObject(i) ?: return@mapNotNull null
                val text = o.optString("text").ifBlank { return@mapNotNull null }
                val start = o.optLong("start_ms", 0L).coerceAtLeast(0L)
                val end = o.optLong("end_ms", start + 2500L).coerceAtLeast(start + 200L)
                OverlayPlan(
                    text = text,
                    startMs = start,
                    endMs = end,
                    position = o.optString("position", "center"),
                    fontSize = o.optInt("font_size", 56).coerceIn(16, 200),
                    color = o.optString("color", "#FFFFFF"),
                    outlineColor = o.optString("outline_color", "#000000"),
                    bold = o.optBoolean("bold", true),
                    boxColor = o.optString("box_color").takeIf { it.isNotBlank() && it != "null" },
                    animation = o.optString("animation", "fade")
                )
            }
            val capcutJson = json.optJSONObject("capcut")
            val stepsJson = capcutJson?.optJSONArray("steps") ?: JSONArray()
            val capcut = CapCutPlan(
                template = capcutJson?.optString("template")?.takeIf { it.isNotBlank() && it != "null" },
                steps = (0 until stepsJson.length()).map { stepsJson.optString(it) },
                autoExport = capcutJson?.optBoolean("auto_export", false) ?: false
            )
            val notesJson = json.optJSONArray("notes") ?: JSONArray()
            return EditPlan(
                title = json.optString("title", "Video mới"),
                summary = json.optString("summary", ""),
                aspectRatio = json.optString("aspect_ratio", "9:16").let {
                    if (it in setOf("9:16", "16:9", "1:1", "4:5")) it else "9:16"
                },
                resolution = json.optString("resolution", "1080p").let {
                    if (it in setOf("720p", "1080p", "4k")) it else "1080p"
                },
                fps = json.optInt("fps", 30).coerceIn(24, 60),
                clips = clips,
                audio = audio,
                subtitles = subtitles,
                effects = effects,
                overlays = overlays,
                capcut = capcut,
                notes = (0 until notesJson.length()).map { notesJson.optString(it) }
            )
        }

        /** Model đôi khi bọc JSON trong ```json ... ``` hoặc thêm lời dẫn. */
        fun extractJsonObject(raw: String): String {
            val trimmed = raw.trim()
            val fence = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(trimmed)
            val candidate = fence?.groupValues?.get(1)?.trim() ?: trimmed
            val start = candidate.indexOf('{')
            val end = candidate.lastIndexOf('}')
            require(start >= 0 && end > start) { "Không tìm thấy JSON trong phản hồi của AI" }
            return candidate.substring(start, end + 1)
        }
    }
}
