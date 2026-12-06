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
                    info.set(0, size, timeUs - baseUs, extractor.sampleFlags, 0)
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

    fun concat(inputs: List<String>, out: String) {
        if (inputs.isEmpty()) throw VideoEngineException("Không có clip để ghép")
        if (inputs.size == 1) { File(inputs[0]).copyTo(File(out), overwrite = true); return }

        val first = MediaProbe.probe(inputs[0])
        inputs.drop(1).forEach { path ->
            val info = MediaProbe.probe(path)
            if (info.videoMime != first.videoMime || info.width != first.width || info.height != first.height) {
                throw VideoEngineException(
                    "Các clip khác định dạng (${first.width}x${first.height} vs ${info.width}x${info.height}). " +
                        "Hãy quay cùng một thiết bị hoặc cài plugin ffmpeg để chuẩn hoá."
                )
            }
        }

        val muxer = android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            var videoTrack = -1
            var audioTrack = -1
            val extractors = ArrayList<MediaExtractor>()
            val videoTrackOf = ArrayList<Int>()
            val audioTrackOf = ArrayList<Int>()
            var offsetUs = 0L

            inputs.forEachIndexed { index, path ->
                val ex = MediaExtractor()
                ex.setDataSource(path)
                extractors.add(ex)
                var v = -1
                var a = -1
                for (i in 0 until ex.trackCount) {
                    val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/") && v < 0) v = i
                    if (mime.startsWith("audio/") && a < 0) a = i
                }
                if (v < 0) throw VideoEngineException("Clip ${File(path).name} không có hình")
                if (index == 0) {
                    videoTrack = muxer.addTrack(ex.getTrackFormat(v))
                    if (a >= 0) audioTrack = muxer.addTrack(ex.getTrackFormat(a))
                    muxer.start()
                }
                videoTrackOf.add(v)
                audioTrackOf.add(a)
            }

            val buffer = java.nio.ByteBuffer.allocateDirect(BUFFER_SIZE)
            val info = android.media.MediaCodec.BufferInfo()

            inputs.indices.forEach { index ->
                val ex = extractors[index]
                val v = videoTrackOf[index]
                val a = audioTrackOf[index]
                ex.selectTrack(v)
                if (a >= 0) ex.selectTrack(a)
                var maxUs = 0L
                while (true) {
                    val size = ex.readSampleData(buffer, 0)
                    if (size < 0) break
                    val trackIndex = ex.sampleTrackIndex
                    val target = when (trackIndex) {
                        v -> videoTrack
                        a -> audioTrack
                        else -> -1
                    }
                    if (target >= 0) {
                        val pts = ex.sampleTime + offsetUs
                        info.set(0, size, pts, ex.sampleFlags, 0)
                        muxer.writeSampleData(target, buffer, info)
                        if (ex.sampleTime > maxUs) maxUs = ex.sampleTime
                    }
                    ex.advance()
                }
                offsetUs += maxUs + 1_000
                ex.release()
            }
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    /** Ghép lại video với track audio khác (nhạc nền / voiceover). muteOriginal=true để bỏ tiếng gốc. */
    fun muxAudio(videoPath: String, audioPath: String?, out: String, muteOriginal: Boolean, maxDurationMs: Long = 0) {
        val videoEx = MediaExtractor()
        val audioEx = MediaExtractor()
        val muxer = android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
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
            val vOut = muxer.addTrack(videoEx.getTrackFormat(vIndex))

            var aOut = -1
            var aIndex = -1
            var useOriginal = false
            if (audioPath != null && File(audioPath).exists()) {
                audioEx.setDataSource(audioPath)
                for (i in 0 until audioEx.trackCount) {
                    val mime = audioEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) { aIndex = i; break }
                }
                if (aIndex < 0) throw VideoEngineException("File audio không có track âm thanh")
                aOut = muxer.addTrack(audioEx.getTrackFormat(aIndex))
            } else if (!muteOriginal && originalAudio >= 0) {
                aOut = muxer.addTrack(videoEx.getTrackFormat(originalAudio))
                aIndex = originalAudio
                useOriginal = true
            }

            muxer.start()
            val buffer = java.nio.ByteBuffer.allocateDirect(BUFFER_SIZE)
            val info = android.media.MediaCodec.BufferInfo()

            val limitUs = if (maxDurationMs > 0) maxDurationMs * 1000 else Long.MAX_VALUE

            videoEx.selectTrack(vIndex)
            while (true) {
                val size = videoEx.readSampleData(buffer, 0)
                if (size < 0 || videoEx.sampleTime > limitUs) break
                info.set(0, size, videoEx.sampleTime, videoEx.sampleFlags, 0)
                muxer.writeSampleData(vOut, buffer, info)
                videoEx.advance()
            }

            if (aOut >= 0) {
                val source = if (useOriginal) videoEx else audioEx
                source.selectTrack(aIndex)
                if (!useOriginal) source.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                while (true) {
                    val size = source.readSampleData(buffer, 0)
                    if (size < 0 || source.sampleTime > limitUs) break
                    info.set(0, size, source.sampleTime, source.sampleFlags, 0)
                    muxer.writeSampleData(aOut, buffer, info)
                    source.advance()
                }
            }
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            videoEx.release()
            audioEx.release()
        }
    }

    /** Trích audio sang .m4a để gửi Whisper. */
    fun extractAudio(src: String, out: String) {
        val extractor = MediaExtractor()
        val muxer = android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            extractor.setDataSource(src)
            var aIndex = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { aIndex = i; break }
            }
            if (aIndex < 0) throw VideoEngineException("Video không có âm thanh để nhận dạng giọng nói")
            val outTrack = muxer.addTrack(extractor.getTrackFormat(aIndex))
            extractor.selectTrack(aIndex)
            muxer.start()
            val buffer = java.nio.ByteBuffer.allocateDirect(BUFFER_SIZE)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, extractor.sampleTime, extractor.sampleFlags, 0)
                muxer.writeSampleData(outTrack, buffer, info)
                extractor.advance()
            }
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            extractor.release()
        }
    }

    companion object {
        private const val BUFFER_SIZE = 1 shl 20
    }
}
