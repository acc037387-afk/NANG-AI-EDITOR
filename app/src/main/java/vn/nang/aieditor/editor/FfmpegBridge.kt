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

    /** Chuẩn hoá mọi clip về cùng kích thước + fps để MediaMuxer ghép được. */
    fun normalize(input: String, width: Int, height: Int, fps: Int, output: String, onLog: (String) -> Unit = {}): Boolean {
        if (!available()) return false
        val filter = "scale=$width:$height:force_original_aspect_ratio=decrease," +
            "pad=$width:$height:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1,fps=$fps"
        return run(
            listOf(
                "-y", "-i", input, "-vf", filter,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart",
                output
            ), onLog
        )
    }

    /** Đổi tốc độ clip (hình + tiếng khớp nhau). */
    fun applySpeed(input: String, speed: Float, output: String, onLog: (String) -> Unit = {}): Boolean {
        if (!available()) return false
        val s = speed.coerceIn(0.25f, 4f)
        if (kotlin.math.abs(s - 1f) < 0.01f) return false
        val videoFilter = "setpts=(PTS-STARTPTS)/$s"
        val audioFilter = buildString {
            var remaining = s
            while (remaining > 2f) { append("atempo=2.0,"); remaining /= 2f }
            while (remaining < 0.5f) { append("atempo=0.5,"); remaining /= 0.5f }
            append("atempo=$remaining")
        }
        return run(
            listOf(
                "-y", "-i", input,
                "-filter_complex", "[0:v]$videoFilter[v];[0:a]$audioFilter[a]",
                "-map", "[v]", "-map", "[a]",
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                "-c:a", "aac", "-b:a", "192k",
                output
            ), onLog
        )
    }

    /** Fade in/out đầu cuối clip – cách nhẹ nhàng để có "chuyển cảnh" mà không cần xfade. */
    fun fadeEdges(input: String, durationMs: Long, fadeMs: Long, output: String, onLog: (String) -> Unit = {}): Boolean {
        if (!available()) return false
        val total = durationMs / 1000.0
        val f = (fadeMs / 1000.0).coerceAtMost(total / 2).coerceAtLeast(0.05)
        val outStart = (total - f).coerceAtLeast(0.0)
        val filter = "fade=t=in:st=0:d=$f,fade=t=out:st=$outStart:d=$f"
        return run(
            listOf(
                "-y", "-i", input, "-vf", filter,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                "-c:a", "copy",
                output
            ), onLog
        )
    }

    fun mixAudio(video: String, music: String, musicVolume: Float, output: String, onLog: (String) -> Unit = {}): Boolean =
        setMusic(video, music, musicVolume, keepOriginal = true, output = output, onLog = onLog)

    /**
     * Gắn nhạc nền với âm lượng mong muốn. keepOriginal=true thì trộn với tiếng gốc,
     * false thì thay hẳn tiếng gốc (dùng khi người dùng chọn mute_original).
     */
    fun setMusic(
        video: String,
        music: String,
        musicVolume: Float,
        keepOriginal: Boolean,
        output: String,
        onLog: (String) -> Unit = {}
    ): Boolean {
        if (!available()) return false
        val vol = musicVolume.coerceIn(0f, 1f)
        return if (keepOriginal) {
            val filter = "[1:a]volume=$vol[m];[0:a][m]amix=inputs=2:duration=first:dropout_transition=2[a]"
            run(
                listOf(
                    "-y", "-i", video, "-stream_loop", "-1", "-i", music,
                    "-filter_complex", filter,
                    "-map", "0:v", "-map", "[a]",
                    "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-shortest",
                    output
                ), onLog
            )
        } else {
            run(
                listOf(
                    "-y", "-i", video, "-stream_loop", "-1", "-i", music,
                    "-filter_complex", "[1:a]volume=$vol[a]",
                    "-map", "0:v", "-map", "[a]",
                    "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-shortest",
                    output
                ), onLog
            )
        }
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
