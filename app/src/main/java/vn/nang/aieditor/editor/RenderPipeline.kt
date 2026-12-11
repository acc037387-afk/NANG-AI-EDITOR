package vn.nang.aieditor.editor

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.nang.aieditor.ai.WhisperClient
import java.io.File

data class RenderProgress(val fraction: Float, val stage: String, val log: String? = null)

data class RenderResult(
    val videoFile: File,
    val videoUri: Uri?,
    val subtitleFile: File?,
    val subtitleUri: Uri?,
    val durationMs: Long,
    val usedFfmpeg: Boolean,
    val warnings: List<String>,
    val transcript: String?
)

/**
 * Ghép toàn bộ kế hoạch thành video thật.
 *
 * Từ 2.0.0 có **hai** đường dựng:
 *  1. `VideoCompositor` (native, GPU) — mặc định. Xử lý được clip khác kích thước,
 *     đổi tốc độ, chữ overlay, nhạc nền có âm lượng. Không cần ffmpeg.
 *  2. Engine ghép cũ (MediaMuxer copy sample + ffmpeg nếu có) — dùng khi kế hoạch
 *     "đơn giản" (cùng kích thước, không overlay, không nhạc) vì nhanh hơn nhiều
 *     và không mất chất lượng do encode lại; đồng thời là lưới an toàn nếu
 *     compositor lỗi trên máy nào đó.
 *
 * Nguyên tắc: **render không bao giờ chết vì thiếu ffmpeg**. Mọi bước cần ffmpeg
 * đều là tuỳ chọn và chỉ thêm cảnh báo.
 */
class RenderPipeline(
    private val context: Context,
    private val engine: NativeVideoEngine,
    private val ffmpeg: FfmpegBridge,
    private val whisper: WhisperClient,
    private val compositor: VideoCompositor = VideoCompositor()
) {

    suspend fun render(
        plan: EditPlan,
        assetPaths: Map<String, String>,
        onProgress: suspend (RenderProgress) -> Unit = {}
    ): RenderResult = withContext(Dispatchers.IO) {
        val warnings = mutableListOf<String>()
        var ffmpegUsed = false
        val work = OutputStore.workDir(context)
        work.listFiles()?.forEach { if (it.isFile && System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }

        if (plan.clips.isEmpty()) {
            throw VideoEngineException("Kế hoạch chưa có clip nào. Hãy thêm video vào Studio rồi yêu cầu lại.")
        }

        val resolved = plan.clips.map { clip ->
            val path = assetPaths[clip.source]
                ?: assetPaths.entries.firstOrNull { it.key.endsWith(clip.source) }?.value
                ?: assetPaths.entries.firstOrNull { clip.source.endsWith(it.key) }?.value
                ?: throw VideoEngineException("Không tìm thấy media cho '${clip.source}'. Hãy thêm lại vào Studio.")
            clip to path
        }

        val (targetW, targetH) = targetDimensions(plan)
        val stamp = System.currentTimeMillis()
        onProgress(RenderProgress(0.02f, "Kiểm tra media"))

        resolved.forEachIndexed { i, (_, path) ->
            val info = MediaProbe.probe(path)
            if (!info.hasVideo) throw VideoEngineException("'${File(path).name}' không phải video")
            onProgress(RenderProgress(0.02f + 0.04f * (i + 1) / resolved.size, "Đọc clip ${i + 1}/${resolved.size}"))
        }

        // ------------------------------------------------ 1) Dựng hình + âm thanh
        val musicPath = plan.audio.backgroundMusic?.let { resolveExtra(it, assetPaths) }
        val voicePath = plan.audio.voiceover?.let { resolveExtra(it, assetPaths) }
        if (plan.audio.backgroundMusic != null && musicPath == null) {
            warnings.add("Không tìm thấy file nhạc nền '${plan.audio.backgroundMusic}'.")
        }

        val simple = plan.overlays.isEmpty() &&
            musicPath == null &&
            voicePath == null &&
            !plan.audio.muteOriginal &&
            resolved.all { kotlin.math.abs(it.first.speed - 1f) < 0.01f } &&
            sameGeometry(resolved)

        var current: File? = null
        var usedNative = false

        if (simple) {
            current = runCatching {
                legacyRender(plan, resolved, targetW, targetH, warnings, onProgress) { ffmpegUsed = true }
            }.onFailure {
                warnings.add("Ghép nhanh không dùng được (${it.message}) – chuyển sang bộ dựng native.")
            }.getOrNull()
        }

        if (current == null) {
            val out = File(work, "comp_$stamp.mp4")
            current = runCatching {
                val request = CompositeRequest(
                    clips = resolved.map { (clip, path) ->
                        CompositeClip(
                            path = path,
                            startMs = clip.startMs ?: 0L,
                            endMs = clip.endMs ?: 0L,
                            speed = clip.speed,
                            volume = clip.volume
                        )
                    },
                    width = targetW,
                    height = targetH,
                    fps = plan.fps,
                    overlays = plan.overlays.map { o ->
                        CompositeOverlay(
                            text = o.text,
                            startMs = o.startMs,
                            endMs = o.endMs,
                            position = o.position,
                            fontSize = o.fontSize,
                            color = o.color,
                            outlineColor = o.outlineColor,
                            bold = o.bold,
                            boxColor = o.boxColor,
                            animation = o.animation
                        )
                    },
                    musicPath = musicPath,
                    musicVolume = plan.audio.musicVolume,
                    originalVolume = 1f,
                    muteOriginal = plan.audio.muteOriginal,
                    outputPath = out.absolutePath
                )
                compositor.render(request) { f ->
                    val stage = when {
                        f < 0.85f -> "Dựng hình ${(f * 100).toInt()}%"
                        f < 0.95f -> "Trộn âm thanh"
                        else -> "Đóng gói"
                    }
                    runBlockingProgress(onProgress, RenderProgress(0.06f + 0.66f * f, stage))
                }
                usedNative = true
                out
            }.onFailure {
                warnings.add("Bộ dựng native lỗi (${it.message ?: it.javaClass.simpleName}).")
            }.getOrNull()
        }

        if (current == null) {
            // Lưới an toàn cuối: engine cũ, có thể cần ffmpeg nhưng ít nhất vẫn chạy.
            current = legacyRender(plan, resolved, targetW, targetH, warnings, onProgress) { ffmpegUsed = true }
        }

        // Voiceover chưa được trộn ở compositor (chỉ có 1 track nhạc) → trộn thêm nếu có ffmpeg.
        if (voicePath != null) {
            if (ffmpeg.available()) {
                val withVoice = File(work, "voice_$stamp.mp4")
                onProgress(RenderProgress(0.74f, "Chồng voiceover"))
                if (ffmpeg.setMusic(current.absolutePath, voicePath, 1f, true, withVoice.absolutePath)) {
                    current = withVoice
                    ffmpegUsed = true
                } else {
                    warnings.add("Không chồng được voiceover – giữ nguyên âm thanh hiện có.")
                }
            } else {
                warnings.add("Voiceover cần plugin ffmpeg để trộn – đã bỏ qua.")
            }
        }

        val baseProbe = MediaProbe.probe(current.absolutePath)

        // ------------------------------------------------ 2) Phụ đề
        var subtitleFile: File? = null
        var subtitleUri: Uri? = null
        var transcriptText: String? = null
        if (plan.subtitles.enabled) {
            onProgress(RenderProgress(0.76f, "Nhận dạng giọng nói (Whisper)"))
            try {
                if (!whisper.configured()) {
                    warnings.add("Chưa cấu hình Whisper key – bỏ qua phụ đề tự động.")
                } else {
                    val audioFile = File(work, "speech_$stamp.m4a")
                    engine.extractAudio(current.absolutePath, audioFile.absolutePath)
                    val transcript = whisper.transcribe(audioFile, plan.subtitles.language)
                    transcriptText = transcript.text
                    var cues = SubtitleWriter.splitLongCues(
                        transcript.segments.map { SubtitleCue(it.startMs, it.endMs, it.text) }
                    )
                    if (cues.isEmpty() && transcript.text.isNotBlank()) {
                        cues = listOf(SubtitleCue(0, baseProbe.durationMs.coerceAtLeast(1000), transcript.text))
                        warnings.add("Whisper không trả mốc thời gian; phụ đề dùng một dòng cho cả video.")
                    }
                    if (cues.isNotEmpty()) {
                        val base = OutputStore.sanitize(plan.title) + "-" + stamp
                        val srt = File(OutputStore.outputDir(context), "$base.srt")
                        srt.writeText(SubtitleWriter.srt(cues), Charsets.UTF_8)
                        subtitleFile = srt
                        subtitleUri = OutputStore.publishText(context, srt, "$base.srt", "application/x-subrip")

                        if (plan.subtitles.burnIn) {
                            onProgress(RenderProgress(0.82f, "Ghi phụ đề vào hình"))
                            val burned = File(work, "burned_$stamp.mp4")
                            val overlays = cues.map { cue ->
                                CompositeOverlay(
                                    text = cue.text,
                                    startMs = cue.startMs,
                                    endMs = cue.endMs,
                                    position = plan.subtitles.style.position,
                                    fontSize = (plan.subtitles.style.fontSize * 3f * targetW / 1080f).toInt().coerceIn(20, 200),
                                    color = plan.subtitles.style.primaryColor,
                                    outlineColor = plan.subtitles.style.outlineColor,
                                    bold = plan.subtitles.style.bold,
                                    animation = "none"
                                )
                            }
                            val ok = runCatching {
                                compositor.render(
                                    CompositeRequest(
                                        clips = listOf(CompositeClip(current.absolutePath)),
                                        width = targetW,
                                        height = targetH,
                                        fps = plan.fps,
                                        overlays = overlays,
                                        originalVolume = 1f,
                                        muteOriginal = false,
                                        outputPath = burned.absolutePath
                                    )
                                )
                                burned.exists() && burned.length() > 4096
                            }.getOrDefault(false)
                            if (ok) {
                                current = burned
                            } else if (ffmpeg.available()) {
                                val ass = File(work, "$base.ass")
                                ass.writeText(
                                    SubtitleWriter.ass(cues, plan.subtitles.style, targetW, targetH),
                                    Charsets.UTF_8
                                )
                                if (ffmpeg.burnSubtitles(current.absolutePath, ass.absolutePath, burned.absolutePath)) {
                                    current = burned
                                    ffmpegUsed = true
                                } else {
                                    warnings.add("Burn phụ đề thất bại – đã xuất kèm file .srt.")
                                }
                            } else {
                                warnings.add("Không ghi được phụ đề vào hình – đã xuất kèm file .srt.")
                            }
                        }
                    } else {
                        warnings.add("Whisper không trả về đoạn phụ đề nào.")
                    }
                    audioFile.delete()
                }
            } catch (e: Exception) {
                warnings.add("Phụ đề: ${e.message}")
            }
        }

        // ------------------------------------------------ 3) Hiệu ứng màu (tuỳ chọn)
        if (plan.effects.isNotEmpty()) {
            if (ffmpeg.available()) {
                val out = File(work, "fx_all_$stamp.mp4")
                onProgress(RenderProgress(0.88f, "Áp hiệu ứng"))
                if (ffmpeg.applyEffects(current.absolutePath, plan.effects, out.absolutePath)) {
                    current = out
                    ffmpegUsed = true
                } else {
                    warnings.add("Hiệu ứng ffmpeg thất bại – giữ nguyên hình gốc.")
                }
            } else {
                warnings.add("Bỏ qua ${plan.effects.size} hiệu ứng màu: chưa cài plugin ffmpeg.")
            }
        }

        // ------------------------------------------------ 4) Xuất
        onProgress(RenderProgress(0.94f, "Lưu vào thư viện"))
        val base = OutputStore.sanitize(plan.title) + "-" + stamp
        val finalFile = File(OutputStore.outputDir(context), "$base.mp4")
        current.copyTo(finalFile, overwrite = true)
        val uri = OutputStore.publishVideo(context, finalFile, "$base.mp4")
        if (uri == null) warnings.add("Không lưu được vào thư viện Movies; file vẫn nằm trong thư mục app.")
        val info = MediaProbe.probe(finalFile.absolutePath)
        if (usedNative) warnings.add("Đã dựng bằng bộ dựng native của NANG (không cần ffmpeg).")
        onProgress(RenderProgress(1f, "Hoàn tất"))
        RenderResult(
            videoFile = finalFile,
            videoUri = uri,
            subtitleFile = subtitleFile,
            subtitleUri = subtitleUri,
            durationMs = info.durationMs,
            usedFfmpeg = ffmpegUsed,
            warnings = warnings,
            transcript = transcriptText
        )
    }

    // ---------------------------------------------------------------- helpers

    private fun sameGeometry(resolved: List<Pair<ClipPlan, String>>): Boolean {
        if (resolved.size <= 1) return true
        val first = MediaProbe.probe(resolved.first().second)
        return resolved.drop(1).all {
            val p = MediaProbe.probe(it.second)
            p.width == first.width && p.height == first.height && p.videoMime == first.videoMime
        }
    }

    /** `onProgress` là suspend nhưng compositor gọi từ luồng IO đồng bộ. */
    private fun runBlockingProgress(
        onProgress: suspend (RenderProgress) -> Unit,
        progress: RenderProgress
    ) {
        kotlinx.coroutines.runBlocking { onProgress(progress) }
    }

    /**
     * Đường cũ: cắt → (tốc độ) → (chuẩn hoá) → ghép → âm thanh. Trả về file đã có tiếng.
     */
    private fun legacyRender(
        plan: EditPlan,
        resolved: List<Pair<ClipPlan, String>>,
        targetW: Int,
        targetH: Int,
        warnings: MutableList<String>,
        onProgress: suspend (RenderProgress) -> Unit,
        onFfmpeg: () -> Unit
    ): File {
        val work = OutputStore.workDir(context)
        val stamp = System.currentTimeMillis()
        val prepared = ArrayList<String>()
        val durations = ArrayList<Long>()

        resolved.forEachIndexed { i, (clip, path) ->
            val info = MediaProbe.probe(path)
            var stageFile = path
            var stageDuration = info.durationMs

            val needsTrim = clip.startMs != null || clip.endMs != null
            if (needsTrim) {
                val start = (clip.startMs ?: 0L).coerceIn(0, (info.durationMs - 200).coerceAtLeast(0))
                val end = (clip.endMs ?: info.durationMs).coerceIn(start + 200, info.durationMs)
                val out = File(work, "trim_${stamp}_$i.mp4")
                engine.trim(path, start, end, out.absolutePath)
                stageFile = out.absolutePath
                stageDuration = (end - start).coerceAtLeast(1)
            }

            if (kotlin.math.abs(clip.speed - 1f) > 0.01f && ffmpeg.available()) {
                val out = File(work, "speed_${stamp}_$i.mp4")
                if (ffmpeg.applySpeed(stageFile, clip.speed, out.absolutePath)) {
                    stageFile = out.absolutePath
                    stageDuration = (stageDuration / clip.speed).toLong().coerceAtLeast(1)
                    onFfmpeg()
                } else {
                    warnings.add("Không đổi được tốc độ clip ${i + 1} – giữ nguyên.")
                }
            }

            if (ffmpeg.available()) {
                val cur = MediaProbe.probe(stageFile)
                if (cur.width != targetW || cur.height != targetH) {
                    val out = File(work, "norm_${stamp}_$i.mp4")
                    if (ffmpeg.normalize(stageFile, targetW, targetH, plan.fps, out.absolutePath)) {
                        stageFile = out.absolutePath
                        onFfmpeg()
                    }
                }
            }

            if (clip.transition != "none" && ffmpeg.available()) {
                val out = File(work, "fx_${stamp}_$i.mp4")
                if (ffmpeg.fadeEdges(stageFile, stageDuration, 400, out.absolutePath)) {
                    stageFile = out.absolutePath
                    onFfmpeg()
                }
            }

            prepared.add(stageFile)
            durations.add(stageDuration)
        }

        val joined = File(work, "joined_$stamp.mp4")
        engine.concat(prepared, joined.absolutePath)
        val joinedInfo = MediaProbe.probe(joined.absolutePath)

        var current = joined
        val music = plan.audio.backgroundMusic?.let { ref ->
            resolved.firstOrNull { it.first.source == ref }?.second
                ?: File(ref).takeIf { it.exists() }?.absolutePath
        }

        if (music != null && ffmpeg.available()) {
            val out = File(work, "audio_${stamp}.mp4")
            if (ffmpeg.setMusic(current.absolutePath, music, plan.audio.musicVolume, !plan.audio.muteOriginal, out.absolutePath) { line ->
                warnings.add(line)
            }) {
                current = out
                onFfmpeg()
            }
        } else if (music != null || plan.audio.muteOriginal) {
            val out = File(work, "audio_native_${stamp}.mp4")
            engine.muxAudio(
                current.absolutePath,
                music,
                out.absolutePath,
                muteOriginal = plan.audio.muteOriginal || music != null,
                maxDurationMs = joinedInfo.durationMs
            )
            current = out
            if (music != null) {
                warnings.add("Chưa có ffmpeg nên nhạc nền ở âm lượng gốc (yêu cầu ${plan.audio.musicVolume}).")
            }
        }
        return current
    }

    private fun targetDimensions(plan: EditPlan): Pair<Int, Int> {
        val short = when (plan.resolution) {
            "720p" -> 720
            "4k" -> 2160
            else -> 1080
        }
        val long = (short * 16) / 9
        return when (plan.aspectRatio) {
            "16:9" -> long to short
            "1:1" -> short to short
            "4:5" -> short to (short * 5) / 4
            else -> short to long
        }
    }

    private fun resolveExtra(reference: String, assetPaths: Map<String, String>): String? {
        assetPaths[reference]?.let { return it }
        assetPaths.entries.firstOrNull { it.key.endsWith(reference) }?.let { return it.value }
        val maybeFile = File(reference)
        if (maybeFile.exists()) return maybeFile.absolutePath
        return null
    }
}
