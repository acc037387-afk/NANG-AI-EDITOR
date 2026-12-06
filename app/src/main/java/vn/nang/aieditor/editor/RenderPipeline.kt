package vn.nang.aieditor.editor

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.nang.aieditor.ai.TranscriptSegment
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
 * Ghép toàn bộ kế hoạch thành video thật: cắt → ghép → âm thanh → phụ đề → xuất 1080p.
 */
class RenderPipeline(
    private val context: Context,
    private val engine: NativeVideoEngine,
    private val ffmpeg: FfmpegBridge,
    private val whisper: WhisperClient
) {

    suspend fun render(
        plan: EditPlan,
        assetPaths: Map<String, String>,
        onProgress: suspend (RenderProgress) -> Unit = {}
    ): RenderResult = withContext(Dispatchers.IO) {
        val warnings = mutableListOf<String>()
        val work = OutputStore.workDir(context)
        work.listFiles()?.forEach { if (it.isFile && System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }

        if (plan.clips.isEmpty()) throw VideoEngineException("Kế hoạch chưa có clip nào. Hãy thêm video vào Studio rồi yêu cầu lại.")

        val resolved = plan.clips.mapIndexed { index, clip ->
            val path = assetPaths[clip.source]
                ?: assetPaths.entries.firstOrNull { it.key.endsWith(clip.source) }?.value
                ?: throw VideoEngineException("Không tìm thấy media cho '${clip.source}'. Hãy thêm lại vào Studio.")
            index to (clip to path)
        }

        onProgress(RenderProgress(0.02f, "Kiểm tra media"))
        val trimmed = ArrayList<String>()
        resolved.forEachIndexed { i, (_, pair) ->
            val (clip, path) = pair
            val info = MediaProbe.probe(path)
            if (!info.hasVideo) throw VideoEngineException("'${File(path).name}' không phải video")
            val needsTrim = clip.startMs != null || clip.endMs != null
            if (needsTrim) {
                val start = (clip.startMs ?: 0L).coerceIn(0, info.durationMs)
                val end = (clip.endMs ?: info.durationMs).coerceIn(start + 200, info.durationMs)
                val out = File(work, "trim_${i}_${System.currentTimeMillis()}.mp4")
                engine.trim(path, start, end, out.absolutePath)
                trimmed.add(out.absolutePath)
            } else {
                trimmed.add(path)
            }
            onProgress(RenderProgress(0.05f + 0.35f * (i + 1) / resolved.size, "Cắt clip ${i + 1}/${resolved.size}"))
        }

        onProgress(RenderProgress(0.42f, "Ghép ${trimmed.size} clip"))
        val joined = File(work, "joined_${System.currentTimeMillis()}.mp4")
        engine.concat(trimmed, joined.absolutePath)
        val joinedInfo = MediaProbe.probe(joined.absolutePath)

        // ----- Âm thanh -----
        onProgress(RenderProgress(0.55f, "Xử lý âm thanh"))
        var current = joined
        val musicPath = plan.audio.backgroundMusic?.let { resolveExtra(it, assetPaths, work) }
        val voicePath = plan.audio.voiceover?.let { resolveExtra(it, assetPaths, work) }

        if (musicPath != null && voicePath != null && ffmpeg.available()) {
            val mixed = File(work, "mix_${System.currentTimeMillis()}.mp4")
            if (ffmpeg.mixAudio(current.absolutePath, musicPath, plan.audio.musicVolume, mixed.absolutePath) { line ->
                    warnings.add(line)
                }) {
                current = mixed
            } else {
                warnings.add("Trộn nhạc + voiceover thất bại, chỉ dùng voiceover.")
            }
        }

        val primaryAudio = when {
            voicePath != null -> voicePath
            musicPath != null -> musicPath
            else -> null
        }

        if (primaryAudio != null || plan.audio.muteOriginal) {
            val out = File(work, "audio_${System.currentTimeMillis()}.mp4")
            engine.muxAudio(
                current.absolutePath,
                primaryAudio,
                out.absolutePath,
                muteOriginal = plan.audio.muteOriginal || primaryAudio != null,
                maxDurationMs = joinedInfo.durationMs
            )
            current = out
        }

        // ----- Phụ đề -----
        var subtitleFile: File? = null
        var subtitleUri: Uri? = null
        var transcriptText: String? = null
        if (plan.subtitles.enabled) {
            onProgress(RenderProgress(0.66f, "Nhận dạng giọng nói (Whisper)"))
            try {
                if (!whisper.configured()) {
                    warnings.add("Chưa cấu hình Whisper key – bỏ qua phụ đề tự động.")
                } else {
                    val audioFile = File(work, "speech_${System.currentTimeMillis()}.m4a")
                    engine.extractAudio(current.absolutePath, audioFile.absolutePath)
                    val transcript = whisper.transcribe(audioFile, plan.subtitles.language)
                    transcriptText = transcript.text
                    val cues = SubtitleWriter.splitLongCues(
                        transcript.segments.map { SubtitleCue(it.startMs, it.endMs, it.text) }
                    )
                    if (cues.isNotEmpty()) {
                        val base = OutputStore.sanitize(plan.title) + "-" + System.currentTimeMillis()
                        val srt = File(OutputStore.outputDir(context), "$base.srt")
                        srt.writeText(SubtitleWriter.srt(cues), Charsets.UTF_8)
                        subtitleFile = srt
                        subtitleUri = OutputStore.publishText(context, srt, "$base.srt", "application/x-subrip")
                        if (plan.subtitles.burnIn) {
                            if (ffmpeg.available()) {
                                val ass = File(work, "$base.ass")
                                ass.writeText(
                                    SubtitleWriter.ass(cues, plan.subtitles.style, joinedInfo.width, joinedInfo.height),
                                    Charsets.UTF_8
                                )
                                val burned = File(work, "burned_${System.currentTimeMillis()}.mp4")
                                onProgress(RenderProgress(0.74f, "Ghi phụ đề vào hình (ffmpeg)"))
                                if (ffmpeg.burnSubtitles(current.absolutePath, ass.absolutePath, burned.absolutePath)) {
                                    current = burned
                                } else {
                                    warnings.add("Burn phụ đề thất bại – đã xuất kèm file .srt.")
                                }
                            } else {
                                warnings.add("Cần plugin ffmpeg để ghi phụ đề trực tiếp vào hình. Đã xuất kèm .srt.")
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

        // ----- Hiệu ứng (ffmpeg tuỳ chọn) -----
        if (plan.effects.isNotEmpty()) {
            if (ffmpeg.available()) {
                val out = File(work, "fx_${System.currentTimeMillis()}.mp4")
                onProgress(RenderProgress(0.80f, "Áp hiệu ứng"))
                if (ffmpeg.applyEffects(current.absolutePath, plan.effects, out.absolutePath)) current = out
                else warnings.add("Hiệu ứng ffmpeg thất bại – giữ nguyên hình gốc.")
            } else {
                warnings.add("Bỏ qua ${plan.effects.size} hiệu ứng màu: chưa cài plugin ffmpeg.")
            }
        }

        // ----- Chuẩn hoá độ phân giải -----
        val target = when (plan.resolution) {
            "720p" -> 720 to 1280
            "4k" -> 2160 to 3840
            else -> 1080 to 1920
        }
        val (tw, th) = if (plan.aspectRatio == "16:9") target.second to target.first else target
        if (ffmpeg.available() && (joinedInfo.width > tw || joinedInfo.height > th)) {
            val scaled = File(work, "scaled_${System.currentTimeMillis()}.mp4")
            onProgress(RenderProgress(0.86f, "Xuất ${plan.resolution}"))
            if (ffmpeg.scaleTo(current.absolutePath, tw, th, scaled.absolutePath)) current = scaled
            else warnings.add("Không scale được về ${plan.resolution}; giữ độ phân giải gốc.")
        } else if (joinedInfo.width > tw) {
            warnings.add("Video gốc ${joinedInfo.width}x${joinedInfo.height} lớn hơn ${plan.resolution}; cài plugin ffmpeg để hạ xuống.")
        }

        // ----- Xuất -----
        onProgress(RenderProgress(0.92f, "Lưu vào thư viện"))
        val base = OutputStore.sanitize(plan.title) + "-" + System.currentTimeMillis()
        val finalFile = File(OutputStore.outputDir(context), "$base.mp4")
        current.copyTo(finalFile, overwrite = true)
        val uri = OutputStore.publishVideo(context, finalFile, "$base.mp4")
        val info = MediaProbe.probe(finalFile.absolutePath)
        onProgress(RenderProgress(1f, "Hoàn tất"))
        RenderResult(
            videoFile = finalFile,
            videoUri = uri,
            subtitleFile = subtitleFile,
            subtitleUri = subtitleUri,
            durationMs = info.durationMs,
            usedFfmpeg = ffmpeg.available(),
            warnings = warnings,
            transcript = transcriptText
        )
    }

    private fun resolveExtra(reference: String, assetPaths: Map<String, String>, work: File): String? {
        assetPaths[reference]?.let { return it }
        assetPaths.entries.firstOrNull { it.key.endsWith(reference) }?.let { return it.value }
        val maybeFile = File(reference)
        if (maybeFile.exists()) return maybeFile.absolutePath
        return null
    }
}
