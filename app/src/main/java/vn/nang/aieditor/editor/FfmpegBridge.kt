package vn.nang.aieditor.editor

import java.io.File

/**
 * Cầu nối tới binary ffmpeg do plugin cài vào filesDir/bin/ffmpeg.
 * Không nhúng ffmpeg vào APK (giấy phép + dung lượng), nên phần nặng là tuỳ chọn.
 */
class FfmpegBridge(private val binDir: File) {

    val binary: File get() = File(binDir, "ffmpeg")

    fun available(): Boolean = binary.exists() && binary.canExecute()

    fun version(): String? = runCatching {
        val p = ProcessBuilder(binary.absolutePath, "-version").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText().lineSequence().firstOrNull()
        p.waitFor()
        text
    }.getOrNull()

    fun burnSubtitles(input: String, assFile: String, output: String, onLog: (String) -> Unit = {}): Boolean {
        if (!available()) return false
        val filter = "subtitles='${assFile.replace("\\", "/").replace(":", "\\:")}'"
        return run(
            listOf(
                "-y", "-i", input,
                "-vf", filter,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                "-c:a", "copy",
                output
            ), onLog
        )
    }

    fun applyEffects(input: String, effects: List<EffectPlan>, output: String, onLog: (String) -> Unit = {}): Boolean {
        if (!available() || effects.isEmpty()) return false
        val filters = effects.mapNotNull { e ->
            when (e.type) {
                "brightness" -> "eq=brightness=${((e.intensity - 0.5f) * 0.4f)}"
                "contrast" -> "eq=contrast=${(0.8f + e.intensity * 0.8f)}"
                "saturation" -> "eq=saturation=${(0.6f + e.intensity * 1.2f)}"
                "sharpen" -> "unsharp=5:5:${(e.intensity * 1.5f)}"
                "vignette" -> "vignette=PI/${(4 + e.intensity * 4).toInt()}"
                "blur" -> "gblur=sigma=${(e.intensity * 6).toInt().coerceAtLeast(1)}"
                else -> null
            }
        }
        if (filters.isEmpty()) return false
        return run(
            listOf(
                "-y", "-i", input,
                "-vf", filters.joinToString(","),
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                "-c:a", "copy",
                output
            ), onLog
        )
    }

    fun scaleTo(input: String, width: Int, height: Int, output: String, onLog: (String) -> Unit = {}): Boolean {
        if (!available()) return false
        val filter = "scale=$width:$height:force_original_aspect_ratio=decrease," +
            "pad=$width:$height:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1"
        return run(
            listOf(
                "-y", "-i", input, "-vf", filter,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                "-c:a", "copy", "-movflags", "+faststart",
                output
            ), onLog
        )
    }

    fun mixAudio(video: String, music: String, musicVolume: Float, output: String, onLog: (String) -> Unit = {}): Boolean {
        if (!available()) return false
        val filter = "[1:a]volume=${musicVolume}[m];[0:a][m]amix=inputs=2:duration=first:dropout_transition=2[a]"
        return run(
            listOf(
                "-y", "-i", video, "-stream_loop", "-1", "-i", music,
                "-filter_complex", filter,
                "-map", "0:v", "-map", "[a]",
                "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-shortest",
                output
            ), onLog
        )
    }

    private fun run(args: List<String>, onLog: (String) -> Unit): Boolean {
        return runCatching {
            val process = ProcessBuilder(listOf(binary.absolutePath) + args)
                .redirectErrorStream(true)
                .start()
            process.inputStream.bufferedReader().forEachLine { line ->
                if (line.isNotBlank()) onLog(line.take(300))
            }
            process.waitFor() == 0
        }.getOrDefault(false)
    }
}
