package vn.nang.aieditor.editor

import java.util.Locale

data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

object SubtitleWriter {

    fun srt(cues: List<SubtitleCue>): String = buildString {
        cues.forEachIndexed { index, cue ->
            append(index + 1).append('\n')
            append(format(cue.startMs)).append(" --> ").append(format(cue.endMs)).append('\n')
            append(cue.text.trim()).append("\n\n")
        }
    }

    fun ass(cues: List<SubtitleCue>, style: SubtitleStyle, width: Int = 1080, height: Int = 1920): String {
        val alignment = when (style.position) {
            "top" -> 8
            "center" -> 5
            else -> 2
        }
        val fontSize = style.fontSize * (height / 1080f) * 2.2f
        val outline = if (style.bold) 3 else 2
        return buildString {
            appendLine("[Script Info]")
            appendLine("ScriptType: v4.00+")
            appendLine("PlayResX: $width")
            appendLine("PlayResY: $height")
            appendLine("WrapStyle: 0")
            appendLine("ScaledBorderAndShadow: yes")
            appendLine()
            appendLine("[V4+ Styles]")
            appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
            appendLine(
                "Style: Nang,${style.fontName},${fontSize.toInt()}," +
                    "${assColor(style.primaryColor)},${assColor(style.primaryColor)},${assColor(style.outlineColor)}," +
                    "&H64000000,${if (style.bold) -1 else 0},0,0,0,100,100,0,0,1,$outline,1,$alignment,60,60,80,1"
            )
            appendLine()
            appendLine("[Events]")
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
            cues.forEach { cue ->
                appendLine(
                    "Dialogue: 0,${assTime(cue.startMs)},${assTime(cue.endMs)},Nang,,0,0,0,,${escape(cue.text)}"
                )
            }
        }
    }

    private fun format(ms: Long): String {
        val h = ms / 3_600_000
        val m = (ms % 3_600_000) / 60_000
        val s = (ms % 60_000) / 1000
        val millis = ms % 1000
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, millis)
    }

    private fun assTime(ms: Long): String {
        val h = ms / 3_600_000
        val m = (ms % 3_600_000) / 60_000
        val s = (ms % 60_000) / 1000
        val cs = (ms % 1000) / 10
        return String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
    }

    /** #RRGGBB -> &HAABBGGRR */
    private fun assColor(hex: String): String {
        val clean = hex.removePrefix("#")
        if (clean.length != 6) return "&H00FFFFFF"
        val r = clean.substring(0, 2)
        val g = clean.substring(2, 4)
        val b = clean.substring(4, 6)
        return "&H00$b$g$r".uppercase(Locale.US)
    }

    private fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace("{", "(")
        .replace("}", ")")
        .replace("\n", "\\N")

    /** Chia phụ đề dài thành câu ngắn để dễ đọc trên điện thoại. */
    fun splitLongCues(cues: List<SubtitleCue>, maxChars: Int = 42): List<SubtitleCue> {
        val result = ArrayList<SubtitleCue>()
        cues.forEach { cue ->
            val text = cue.text.trim()
            if (text.length <= maxChars) {
                result.add(cue.copy(text = text))
            } else {
                val parts = mutableListOf<String>()
                var current = StringBuilder()
                text.split(' ').forEach { word ->
                    if (current.length + word.length + 1 > maxChars && current.isNotEmpty()) {
                        parts.add(current.toString())
                        current = StringBuilder()
                    }
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(word)
                }
                if (current.isNotEmpty()) parts.add(current.toString())
                val total = (cue.endMs - cue.startMs).coerceAtLeast(400)
                val per = total / parts.size
                parts.forEachIndexed { i, part ->
                    result.add(
                        SubtitleCue(
                            cue.startMs + i * per,
                            cue.startMs + (i + 1) * per,
                            part
                        )
                    )
                }
            }
        }
        return result
    }
}
