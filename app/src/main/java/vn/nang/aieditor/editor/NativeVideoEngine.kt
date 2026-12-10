package vn.nang.aieditor.editor

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File

data class MediaInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val videoMime: String?,
    val audioMime: String?,
    val bitrate: Int
) {
    val hasVideo: Boolean get() = videoMime != null
    val hasAudio: Boolean get() = audioMime != null
    val aspect: Float get() = if (height == 0) 0f else width.toFloat() / height
}

object MediaProbe {

    /**
     * Đọc thông tin video từ `content://` URI (MediaStore / SAF) thay vì đường dẫn file.
     * Dùng để KIỂM CHỨNG bản sao đã xuất ra MediaStore có đúng thời lượng như bản gốc
     * hay không — trước đây app không kiểm tra nên CapCut chỉ nhận được một phần video.
     */
    fun probeUri(context: android.content.Context, uri: android.net.Uri): MediaInfo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) { val t = width; width = height; height = t }
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != null
            return MediaInfo(
                duration, width, height, rotation,
                if (hasVideo) "video/unknown" else null,
                if (hasAudio) "audio/unknown" else null,
                bitrate
            )
        } finally {
            retriever.release()
        }
    }

    fun probe(path: String): MediaInfo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) { val t = width; width = height; height = t }
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
            val (v, a) = trackMimes(path)
            return MediaInfo(duration, width, height, rotation, v, a, bitrate)
        } finally {
            retriever.release()
        }
    }

    private fun trackMimes(path: String): Pair<String?, String?> {
        val extractor = MediaExtractor()
        var video: String? = null
        var audio: String? = null
        try {
            extractor.setDataSource(path)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && video == null) video = mime
                if (mime.startsWith("audio/") && audio == null) audio = mime
            }
        } catch (_: Exception) {
        } finally {
            extractor.release()
        }
        return video to audio
    }
}

class VideoEngineException(message: String) : Exception(message)

/**
 * Dựng video bằng MediaExtractor/MediaMuxer có sẵn trong Android:
 * cắt, ghép, bỏ tiếng, thay nhạc nền. Không cần thư viện ngoài nên build luôn ổn định.
 * Các hiệu ứng nặng (burn phụ đề, filter màu) đi qua FfmpegBridge nếu plugin ffmpeg được cài.
 */
class NativeVideoEngine {

    fun trim(src: String, startMs: Long, endMs: Long, out: String) {
        require(File(src).exists()) { "Không thấy file nguồn: $src" }
        require(endMs > startMs) { "Mốc cắt không hợp lệ ($startMs → $endMs ms)" }
        val extractor = MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        try {
            extractor.setDataSource(src)
            muxer = android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val indexMap = HashMap<Int, Int>()
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    indexMap[i] = muxer.addTrack(format)
                }
            }
            if (indexMap.isEmpty()) throw VideoEngineException("File không có track video/audio hợp lệ")
            muxer.start()

            extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = java.nio.ByteBuffer.allocateDirect(BUFFER_SIZE)
            val info = android.media.MediaCodec.BufferInfo()
            var baseUs = -1L
            var lastUs = 0L
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val timeUs = extractor.sampleTime
                if (timeUs > endMs * 1000) break
                if (baseUs < 0) baseUs = timeUs
                val track = indexMap[extractor.sampleTrackIndex]
                if (track != null) {
                    // Audio có thể bắt đầu trước video vài ms sau khi seek → không được ghi PTS âm.
                    info.set(0, size, (timeUs - baseUs).coerceAtLeast(0), extractor.sampleFlags)
                    muxer.writeSampleData(track, buffer, info)
                    lastUs = timeUs - baseUs
                }
                extractor.advance()
            }
            if (lastUs <= 0) throw VideoEngineException("Đoạn cắt rỗng – kiểm tra lại mốc thời gian")
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    /**
     * Ghép nhiều clip. Track audio lấy từ clip ĐẦU TIÊN CÓ TIẾNG (không phải clip đầu tiên),
     * nếu không thì clip câm đứng đầu sẽ làm mất tiếng của toàn bộ video.
     */
    fun concat(inputs: List<String>, out: String) {
        if (inputs.isEmpty()) throw VideoEngineException("Không có clip để ghép")
        if (inputs.size == 1) { File(inputs[0]).copyTo(File(out), overwrite = true); return }

        val probes = inputs.map { MediaProbe.probe(it) }
        val first = probes[0]
        if (!first.hasVideo) throw VideoEngineException("'${File(inputs[0]).name}' không có hình")
        probes.drop(1).forEachIndexed { i, info ->
            if (!info.hasVideo) throw VideoEngineException("'${File(inputs[i + 1]).name}' không có hình")
            if (info.width != first.width || info.height != first.height || info.videoMime != first.videoMime) {
                throw VideoEngineException(
                    "Các clip khác định dạng (${first.width}x${first.height} vs ${info.width}x${info.height}). " +
                        "Cài plugin ffmpeg để tự chuẩn hoá, hoặc quay cùng một thiết bị."
                )
            }
        }

        val extractors = ArrayList<MediaExtractor>()
        val videoTracks = IntArray(inputs.size) { -1 }
        val audioTracks = IntArray(inputs.size) { -1 }
        var muxer: android.media.MediaMuxer? = null
        try {
            inputs.forEachIndexed { index, path ->
                val ex = MediaExtractor()
                ex.setDataSource(path)
                extractors.add(ex)
                for (i in 0 until ex.trackCount) {
                    val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/") && videoTracks[index] < 0) videoTracks[index] = i
                    if (mime.startsWith("audio/") && audioTracks[index] < 0) audioTracks[index] = i
                }
                if (videoTracks[index] < 0) throw VideoEngineException("Clip ${File(path).name} không có hình")
            }

            val audioSrc = inputs.indices.firstOrNull { audioTracks[it] >= 0 }
            val audioMime = audioSrc?.let { probes[it].audioMime }

            muxer = android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val videoOut = muxer.addTrack(extractors[0].getTrackFormat(videoTracks[0]))
            val audioOut = if (audioSrc != null) {
                muxer.addTrack(extractors[audioSrc].getTrackFormat(audioTracks[audioSrc]))
            } else -1
            muxer.start()

            val buffer = java.nio.ByteBuffer.allocateDirect(BUFFER_SIZE)
            val info = android.media.MediaCodec.BufferInfo()
            var offsetUs = 0L

            inputs.indices.forEach { index ->
                val ex = extractors[index]
                ex.selectTrack(videoTracks[index])
                val canUseAudio = audioOut >= 0 && audioTracks[index] >= 0 && probes[index].audioMime == audioMime
                if (canUseAudio) ex.selectTrack(audioTracks[index])
                var maxUs = 0L
                while (true) {
                    val size = ex.readSampleData(buffer, 0)
                    if (size < 0) break
                    val ti = ex.sampleTrackIndex
                    val target = when {
                        ti == videoTracks[index] -> videoOut
                        canUseAudio && ti == audioTracks[index] -> audioOut
                        else -> -1
                    }
                    if (target >= 0) {
                        val pts = (ex.sampleTime + offsetUs).coerceAtLeast(0)
                        info.set(0, size, pts, ex.sampleFlags)
                        muxer.writeSampleData(target, buffer, info)
                    }
                    if (ex.sampleTime > maxUs) maxUs = ex.sampleTime
                    ex.advance()
                }
                offsetUs += maxUs + 1_000
                runCatching { ex.release() }
            }
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractors.forEach { runCatching { it.release() } }
        }
    }

    /**
     * Ghép lại video với track audio khác (nhạc nền / voiceover). muteOriginal=true để bỏ tiếng gốc.
     * Lưu ý: khi giữ tiếng gốc phải select CẢ track video và track audio rồi seek lại từ đầu,
     * nếu không extractor đã ở cuối file và track audio xuất ra rỗng (video mất tiếng).
     */
    fun muxAudio(videoPath: String, audioPath: String?, out: String, muteOriginal: Boolean, maxDurationMs: Long = 0) {
        val videoEx = MediaExtractor()
        val audioEx = MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        try {
            videoEx.setDataSource(videoPath)
            var vIndex = -1
            var originalAudio = -1
            for (i in 0 until videoEx.trackCount) {
                val mime = videoEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && vIndex < 0) vIndex = i
                if (mime.startsWith("audio/") && originalAudio < 0) originalAudio = i
            }
            if (vIndex < 0) throw VideoEngineException("Không có track hình trong video")

            var aIndex = -1
            var useOriginal = false
            if (audioPath != null && File(audioPath).exists()) {
                audioEx.setDataSource(audioPath)
                for (i in 0 until audioEx.trackCount) {
                    val mime = audioEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) { aIndex = i; break }
                }
                if (aIndex < 0) throw VideoEngineException("File audio không có track âm thanh")
            } else if (!muteOriginal && originalAudio >= 0) {
                aIndex = originalAudio
                useOriginal = true
            }

            muxer = android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vOut = muxer.addTrack(videoEx.getTrackFormat(vIndex))
            val aOut = when {
                useOriginal -> muxer.addTrack(videoEx.getTrackFormat(aIndex))
                aIndex >= 0 -> muxer.addTrack(audioEx.getTrackFormat(aIndex))
                else -> -1
            }
            muxer.start()

            val buffer = java.nio.ByteBuffer.allocateDirect(BUFFER_SIZE)
            val info = android.media.MediaCodec.BufferInfo()
            val limitUs = if (maxDurationMs > 0) maxDurationMs * 1000 else Long.MAX_VALUE

            videoEx.selectTrack(vIndex)
            if (useOriginal) videoEx.selectTrack(aIndex)
            while (true) {
                val size = videoEx.readSampleData(buffer, 0)
                if (size < 0) break
                val t = videoEx.sampleTime
                if (t > limitUs) break
                if (videoEx.sampleTrackIndex == vIndex) {
                    info.set(0, size, t.coerceAtLeast(0), videoEx.sampleFlags)
                    muxer.writeSampleData(vOut, buffer, info)
                }
                videoEx.advance()
            }

            if (aOut >= 0) {
                val source = if (useOriginal) videoEx else audioEx
                if (!useOriginal) source.selectTrack(aIndex)
                source.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                while (true) {
                    val size = source.readSampleData(buffer, 0)
                    if (size < 0) break
                    val t = source.sampleTime
                    if (t > limitUs) break
                    if (!useOriginal || source.sampleTrackIndex == aIndex) {
                        info.set(0, size, t.coerceAtLeast(0), source.sampleFlags)
                        muxer.writeSampleData(aOut, buffer, info)
                    }
                    source.advance()
                }
            }
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { videoEx.release() }
            runCatching { audioEx.release() }
        }
    }

    /** Trích audio sang .m4a để gửi Whisper. */
    fun extractAudio(src: String, out: String) {
        val extractor = MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        try {
            extractor.setDataSource(src)
            var aIndex = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { aIndex = i; break }
            }
            if (aIndex < 0) throw VideoEngineException("Video không có âm thanh để nhận dạng giọng nói")
            muxer = android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(extractor.getTrackFormat(aIndex))
            extractor.selectTrack(aIndex)
            muxer.start()
            val buffer = java.nio.ByteBuffer.allocateDirect(BUFFER_SIZE)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, extractor.sampleTime.coerceAtLeast(0), extractor.sampleFlags)
                muxer.writeSampleData(outTrack, buffer, info)
                extractor.advance()
            }
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    companion object {
        private const val BUFFER_SIZE = 1 shl 20
    }
}
