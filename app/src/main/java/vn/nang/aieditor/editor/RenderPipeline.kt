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
 * Ghép toàn bộ kế hoạch thành video thật:
 * cắt → tốc độ → chuẩn hoá → chuyển cảnh → ghép → âm thanh → phụ đề → hiệu ứng → xuất.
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

        onProgress(RenderProgress(0.02f, "Kiểm tra media"))
        val prepared = ArrayList<String>()
        val durations = ArrayList<Long>()
        val stamp = System.currentTimeMillis()

        resolved.forEachIndexed { i, (clip, path) ->
            val info = MediaProbe.probe(path)
            if (!info.hasVideo) throw VideoEngineException("'${File(path).name}' không phải video")

            var stageFile = path
            var stageDuration = info.durationMs

            // 1) Cắt bằng engine gốc (nhanh, không re-encode).
            val needsTrim = clip.startMs != null || clip.endMs != null
            if (needsTrim) {
                val start = (clip.startMs ?: 0L).coerceIn(0, (info.durationMs - 200).coerceAtLeast(0))
                val end = (clip.endMs ?: info.durationMs).coerceIn(start + 200, info.durationMs)
                val out = File(work, "trim_${stamp}_$i.mp4")
                engine.trim(path, start, end, out.absolutePath)
                stageFile = out.absolutePath
                stageDuration = (end - start).coerceAtLeast(1)
            }

            // 2) Tốc độ (chỉ ffmpeg làm được).
            if (kotlin.math.abs(clip.speed - 1f) > 0.01f) {
                if (ffmpeg.available()) {
                    val out = File(work, "speed_${stamp}_$i.mp4")
                    if (ffmpeg.applySpeed(stageFile, clip.speed, out.absolutePath)) {
                        stageFile = out.absolutePath
                        stageDuration = (stageDuration / clip.speed).toLong().coerceAtLeast(1)
                        ffmpegUsed = true
                    } else {
                        warnings.add("Không đổi được tốc độ clip ${i + 1} – giữ nguyên.")
                    }
                } else {
                    warnings.add("Bỏ qua tốc độ ${clip.speed}x cho clip ${i + 1}: cần plugin ffmpeg.")
                }
            }

            // 3) Chuẩn hoá kích thước/fps để ghép được và đúng độ phân giải xuất.
            if (ffmpeg.available()) {
                val cur = MediaProbe.probe(stageFile)
                if (cur.width != targetW || cur.height != targetH) {
                    val out = File(work, "norm_${stamp}_$i.mp4")
                    if (ffmpeg.normalize(stageFile, targetW, targetH, plan.fps, out.absolutePath)) {
                        stageFile = out.absolutePath
                        ffmpegUsed = true
                    } else {
                        warnings.add("Không chuẩn hoá được clip ${i + 1} về ${targetW}x$targetH.")
                    }
                }
            }

            // 4) Chuyển cảnh: fade mềm ở hai đầu clip.
            if (clip.transition != "none" && ffmpeg.available()) {
                val out = File(work, "fx_${stamp}_$i.mp4")
                if (ffmpeg.fadeEdges(stageFile, stageDuration, 400, out.absolutePath)) {
                    stageFile = out.absolutePath
                    ffmpegUsed = true
                }
            } else if (clip.transition != "none") {
                warnings.add("Bỏ qua chuyển cảnh '${clip.transition}' cho clip ${i + 1}: cần plugin ffmpeg.")
            }

            prepared.add(stageFile)
            durations.add(stageDuration)
            onProgress(RenderProgress(0.05f + 0.35f * (i + 1) / resolved.size, "Chuẩn bị clip ${i + 1}/${resolved.size}"))
        }

        // Nếu không có ffmpeg mà các clip khác kích thước, báo trước cho người dùng.
        if (!ffmpeg.available()) {
            val firstInfo = MediaProbe.probe(prepared.first())
            prepared.drop(1).forEachIndexed { i, p ->
                val info = MediaProbe.probe(p)
                if (info.width != firstInfo.width || info.height != firstInfo.height) {
                    throw VideoEngineException(
                        "Clip ${i + 2} khác kích thước (${info.width}x${info.height} vs ${firstInfo.width}x${firstInfo.height}). " +
                            "Cài plugin ffmpeg trong tab Plugin để app tự chuẩn hoá và ghép."
                    )
                }
            }
        }

        onProgress(RenderProgress(0.42f, "Ghép ${prepared.size} clip"))
        val joined = File(work, "joined_$stamp.mp4")
        engine.concat(prepared, joined.absolutePath)
        val joinedInfo = MediaProbe.probe(joined.absolutePath)

        // ----- Âm thanh -----
        onProgress(RenderProgress(0.55f, "Xử lý âm thanh"))
        var current = joined
        val musicPath = plan.audio.backgroundMusic?.let { resolveExtra(it, assetPaths) }
        val voicePath = plan.audio.voiceover?.let { resolveExtra(it, assetPaths) }
        if (plan.audio.backgroundMusic != null && musicPath == null) {
            warnings.add("Không tìm thấy file nhạc nền '${plan.audio.backgroundMusic}'.")
        }
        if (plan.audio.voiceover != null && voicePath == null) {
            warnings.add("Không tìm thấy file voiceover '${plan.audio.voiceover}'.")
        }

        val music = when {
            musicPath != null && voicePath != null -> musicPath
            voicePath != null -> voicePath
            else -> musicPath
        }
        if (musicPath != null && voicePath != null && ffmpeg.available()) {
            // Có cả nhạc và voiceover: trộn nhạc trước, rồi chồng giọng nói lên.
            val withMusic = File(work, "music_${stamp}.mp4")
            onProgress(RenderProgress(0.58f, "Trộn nhạc nền"))
            if (ffmpeg.setMusic(current.absolutePath, musicPath, plan.audio.musicVolume, true, withMusic.absolutePath)) {
                val withVoice = File(work, "voice_${stamp}.mp4")
                onProgress(RenderProgress(0.62f, "Chồng voiceover"))
                if (ffmpeg.setMusic(withMusic.absolutePath, voicePath, 1f, true, withVoice.absolutePath)) {
                    current = withVoice
                    ffmpegUsed = true
                } else {
                    current = withMusic
                    ffmpegUsed = true
                    warnings.add("Không chồng được voiceover – chỉ có nhạc nền.")
                }
            } else {
                warnings.add("Trộn nhạc nền thất bại – thử ghép track đơn giản.")
            }
        } else if (music != null && ffmpeg.available()) {
            val out = File(work, "audio_${stamp}.mp4")
            onProgress(RenderProgress(0.60f, "Trộn âm thanh"))
            val ok = ffmpeg.setMusic(
                current.absolutePath,
                music,
                plan.audio.musicVolume,
                keepOriginal = !plan.audio.muteOriginal,
                output = out.absolutePath
            ) { line -> warnings.add(line) }
            if (ok) {
                current = out
                ffmpegUsed = true
            } else {
                warnings.add("Trộn nhạc bằng ffmpeg thất bại – thử cách ghép track đơn giản.")
            }
        }

        val audioHandledByFfmpeg = current !== joined
        if (!audioHandledByFfmpeg && (music != null || plan.audio.muteOriginal)) {
            val out = File(work, "audio_native_${stamp}.mp4")
            engine.muxAudio(
                current.absolutePath,
                music,
                out.absolutePath,
                muteOriginal = plan.audio.muteOriginal || music != null,
                maxDurationMs = joinedInfo.durationMs
            )
            current = out
        }
        if (music != null && !ffmpeg.available()) {
            warnings.add("Chưa có ffmpeg nên không áp được âm lượng nhạc (${plan.audio.musicVolume}); nhạc được gắn ở âm lượng gốc.")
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
                    val audioFile = File(work, "speech_${stamp}.m4a")
                    engine.extractAudio(current.absolutePath, audioFile.absolutePath)
                    val transcript = whisper.transcribe(audioFile, plan.subtitles.language)
                    transcriptText = transcript.text
                    var cues = SubtitleWriter.splitLongCues(
                        transcript.segments.map { SubtitleCue(it.startMs, it.endMs, it.text) }
                    )
                    if (cues.isEmpty() && transcript.text.isNotBlank()) {
                        // Một số endpoint không trả segments – vẫn tạo được phụ đề 1 dòng.
                        cues = listOf(SubtitleCue(0, joinedInfo.durationMs.coerceAtLeast(1000), transcript.text))
                        warnings.add("Whisper không trả mốc thời gian; phụ đề dùng một dòng cho cả video.")
                    }
                    if (cues.isNotEmpty()) {
                        val base = OutputStore.sanitize(plan.title) + "-" + stamp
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
                                val burned = File(work, "burned_$stamp.mp4")
                                onProgress(RenderProgress(0.74f, "Ghi phụ đề vào hình (ffmpeg)"))
                                if (ffmpeg.burnSubtitles(current.absolutePath, ass.absolutePath, burned.absolutePath)) {
                                    current = burned
                                    ffmpegUsed = true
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
                val out = File(work, "fx_all_$stamp.mp4")
                onProgress(RenderProgress(0.80f, "Áp hiệu ứng"))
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

        // ----- Chuẩn hoá độ phân giải lần cuối (nếu chưa chuẩn hoá ở trên) -----
        val finalProbe = MediaProbe.probe(current.absolutePath)
        if (ffmpeg.available() && (finalProbe.width != targetW || finalProbe.height != targetH)) {
            val scaled = File(work, "scaled_$stamp.mp4")
            onProgress(RenderProgress(0.86f, "Xuất ${plan.resolution}"))
            if (ffmpeg.scaleTo(current.absolutePath, targetW, targetH, scaled.absolutePath)) {
                current = scaled
                ffmpegUsed = true
            } else {
                warnings.add("Không scale được về ${plan.resolution}; giữ độ phân giải gốc.")
            }
        } else if (!ffmpeg.available() && finalProbe.width > targetW) {
            warnings.add(
                "Video gốc ${finalProbe.width}x${finalProbe.height} lớn hơn ${plan.resolution}; " +
                    "cài plugin ffmpeg để hạ xuống đúng độ phân giải."
            )
        }

        // ----- Xuất -----
        onProgress(RenderProgress(0.92f, "Lưu vào thư viện"))
        val base = OutputStore.sanitize(plan.title) + "-" + stamp
        val finalFile = File(OutputStore.outputDir(context), "$base.mp4")
        current.copyTo(finalFile, overwrite = true)
        val uri = OutputStore.publishVideo(context, finalFile, "$base.mp4")
        if (uri == null) warnings.add("Không lưu được vào thư viện Movies; file vẫn nằm trong thư mục app.")
        val info = MediaProbe.probe(finalFile.absolutePath)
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
