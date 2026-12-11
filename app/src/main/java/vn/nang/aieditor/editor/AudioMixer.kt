package vn.nang.aieditor.editor

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.min

/**
 * Một track âm thanh đưa vào bộ trộn.
 *
 * `atMs` là vị trí đặt track trên timeline (0 = đầu video).
 * `speed` > 1 ⇒ track ngắn lại (đổi tốc độ kéo theo đổi cao độ, giống CapCut).
 * `loop` = true dùng cho nhạc nền ngắn hơn video.
 */
data class AudioTrackSpec(
    val path: String,
    val atMs: Long = 0,
    val startMs: Long = 0,
    val endMs: Long = 0,
    val volume: Float = 1f,
    val speed: Float = 1f,
    val loop: Boolean = false
)

/**
 * Trộn âm thanh **hoàn toàn bằng API có sẵn của Android** (không cần ffmpeg).
 *
 * Vì sao phải viết lớp này: `NativeVideoEngine.muxAudio` chỉ *thay* track âm thanh,
 * không trộn được. Người dùng muốn "nhạc nền 25% + tiếng gốc 100%" — đúng thứ video
 * TikTok trình diễn — nên phải decode ra PCM, cộng mẫu, rồi encode lại AAC.
 *
 * Toàn bộ tính bằng Float để không bị cắt tiếng khi cộng nhiều nguồn, chỉ clamp ở bước cuối.
 */
class AudioMixer {

    private data class Pcm(
        val samples: ShortArray,
        val channels: Int,
        val rate: Int
    ) {
        val frames: Int get() = if (channels <= 0) 0 else samples.size / channels
    }

    /**
     * @return true nếu đã ghi ra file AAC; false nếu không có nguồn nào đọc được.
     */
    fun mix(
        tracks: List<AudioTrackSpec>,
        totalDurationMs: Long,
        outPath: String,
        onProgress: (Float) -> Unit = {}
    ): Boolean {
        if (totalDurationMs <= 0L) return false
        val totalFrames = (totalDurationMs * OUT_RATE / 1000L).toInt().coerceAtLeast(1)
        val acc = FloatArray(totalFrames * OUT_CHANNELS)
        var used = 0

        tracks.forEachIndexed { index, spec ->
            if (!File(spec.path).exists()) return@forEachIndexed
            val pcm = runCatching { decodePcm(spec.path) }.getOrNull() ?: return@forEachIndexed
            if (pcm.frames <= 0) return@forEachIndexed
            mixOne(acc, totalFrames, pcm, spec)
            used++
            onProgress(0.15f + 0.55f * (index + 1) / tracks.size.coerceAtLeast(1))
        }

        if (used == 0) return false
        onProgress(0.75f)
        return encodeAac(acc, outPath)
    }

    /** Cộng một track vào bộ đệm Float (interleaved stereo). */
    private fun mixOne(acc: FloatArray, totalFrames: Int, pcm: Pcm, spec: AudioTrackSpec) {
        val srcRate = pcm.rate.coerceAtLeast(8000)
        val srcStart = ((spec.startMs * srcRate) / 1000L).toInt().coerceIn(0, pcm.frames)
        val srcEnd = if (spec.endMs > spec.startMs) {
            ((spec.endMs * srcRate) / 1000L).toInt().coerceIn(srcStart, pcm.frames)
        } else pcm.frames
        val srcLen = srcEnd - srcStart
        if (srcLen <= 1) return

        val speed = spec.speed.coerceIn(0.25f, 4f)
        val outStart = ((spec.atMs * OUT_RATE) / 1000L).toInt().coerceIn(0, totalFrames)
        // Số khung hình đích mà track này chiếm trên timeline.
        val naturalOut = (srcLen.toDouble() / speed * OUT_RATE / srcRate).toInt()
        val nMax = if (spec.loop) totalFrames - outStart else min(naturalOut, totalFrames - outStart)
        if (nMax <= 0) return

        val vol = spec.volume.coerceIn(0f, 4f)
        val step = speed.toDouble() * srcRate / OUT_RATE
        val lastIdx = srcLen - 1

        for (n in 0 until nMax) {
            var pos = n * step
            if (spec.loop) {
                pos %= srcLen.toDouble()
            } else if (pos >= srcLen) {
                break
            }
            val i0 = floor(pos).toInt().coerceIn(0, lastIdx)
            val frac = (pos - i0).toFloat()
            val i1 = min(i0 + 1, lastIdx)
            val dst = (outStart + n) * OUT_CHANNELS
            if (dst + 1 >= acc.size) break
            val b0 = (srcStart + i0) * pcm.channels
            val b1 = (srcStart + i1) * pcm.channels
            for (ch in 0 until OUT_CHANNELS) {
                val sc = if (pcm.channels == 1) 0 else min(ch, pcm.channels - 1)
                val s0 = pcm.samples[b0 + sc].toFloat()
                val s1 = pcm.samples[b1 + sc].toFloat()
                acc[dst + ch] += ((s0 + (s1 - s0) * frac) / 32768f) * vol
            }
        }
    }

    // ---------------------------------------------------------------- decode

    private fun decodePcm(path: String): Pcm? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    track = i
                    format = f
                    break
                }
            }
            if (track < 0 || format == null) return null
            extractor.selectTrack(track)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var rate = format.getIntOr(MediaFormat.KEY_SAMPLE_RATE, OUT_RATE)
            var channels = format.getIntOr(MediaFormat.KEY_CHANNEL_COUNT, OUT_CHANNELS)

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()

            val sink = ByteArrayOutputStream(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var isFloat = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        val size = if (buf == null) -1 else extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outIdx = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = decoder.outputFormat
                        rate = of.getIntOr(MediaFormat.KEY_SAMPLE_RATE, rate)
                        channels = of.getIntOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                        isFloat = of.getIntOr(MediaFormat.KEY_PCM_ENCODING, 2) == 4
                    }

                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit

                    else -> if (outIdx >= 0) {
                        val buf = decoder.getOutputBuffer(outIdx)
                        if (buf != null && info.size > 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            if (isFloat) {
                                val fb = buf.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                                while (fb.hasRemaining()) {
                                    val v = (fb.get().coerceIn(-1f, 1f) * 32767f).toInt()
                                    sink.write(v and 0xFF)
                                    sink.write((v shr 8) and 0xFF)
                                }
                            } else {
                                val bytes = ByteArray(info.size)
                                buf.get(bytes)
                                sink.write(bytes, 0, bytes.size)
                            }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        decoder.releaseOutputBuffer(outIdx, false)
                    }
                }
            }

            val raw = sink.toByteArray()
            if (raw.size < 4) return null
            val shorts = ShortArray(raw.size / 2)
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
            return Pcm(shorts, channels.coerceIn(1, 2), rate)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    // ---------------------------------------------------------------- encode

    private fun encodeAac(acc: FloatArray, outPath: String): Boolean {
        val target = File(outPath)
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()

        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            val format = MediaFormat.createAudioFormat(OUT_MIME, OUT_RATE, OUT_CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            encoder = MediaCodec.createEncoderByType(OUT_MIME)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val info = MediaCodec.BufferInfo()
            val chunkFrames = 2048
            val totalFrames = acc.size / OUT_CHANNELS
            var fedFrames = 0
            var trackIndex = -1
            var muxerStarted = false
            var outputDone = false

            while (!outputDone) {
                // --- nạp PCM
                if (fedFrames < totalFrames) {
                    val inIdx = encoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = encoder.getInputBuffer(inIdx) ?: continue
                        buf.clear()
                        val frames = min(chunkFrames, totalFrames - fedFrames)
                        val shorts = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        for (i in 0 until frames * OUT_CHANNELS) {
                            val v = (acc[fedFrames * OUT_CHANNELS + i].coerceIn(-1f, 1f) * 32767f).toInt()
                            shorts.put(v.toShort())
                        }
                        val ptsUs = fedFrames * 1_000_000L / OUT_RATE
                        encoder.queueInputBuffer(inIdx, 0, frames * OUT_CHANNELS * 2, ptsUs, 0)
                        fedFrames += frames
                    }
                } else if (fedFrames >= totalFrames) {
                    val inIdx = encoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        encoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fedFrames = totalFrames + 1
                    }
                }

                // --- lấy AAC
                val outIdx = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }

                    outIdx >= 0 -> {
                        val buf = encoder.getOutputBuffer(outIdx)
                        if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            if (muxerStarted) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, buf, info)
                            }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        encoder.releaseOutputBuffer(outIdx, false)
                    }
                }
            }
            return target.exists() && target.length() > 1024
        } catch (e: Exception) {
            runCatching { target.delete() }
            return false
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { if (muxerStartedSafely(muxer)) muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun muxerStartedSafely(muxer: MediaMuxer?): Boolean = muxer != null

    private fun MediaFormat.getIntOr(key: String, def: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(def) else def

    companion object {
        private const val OUT_MIME = "audio/mp4a-latm"
        private const val OUT_RATE = 44_100
        private const val OUT_CHANNELS = 2
    }
}
