package vn.nang.aieditor.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Một đoạn footage đưa vào bộ dựng. Mốc thời gian tính bằng ms trên file gốc. */
data class CompositeClip(
    val path: String,
    val startMs: Long = 0,
    val endMs: Long = 0,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val rotationDeg: Int = 0
) {
    val effectiveEndMs: Long get() = if (endMs > startMs) endMs else Long.MAX_VALUE
}

/** Chữ / nhãn vẽ đè lên hình. Mốc thời gian tính bằng ms trên timeline đầu ra. */
data class CompositeOverlay(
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

data class CompositeRequest(
    val clips: List<CompositeClip>,
    val width: Int,
    val height: Int,
    val fps: Int = 30,
    val overlays: List<CompositeOverlay> = emptyList(),
    val musicPath: String? = null,
    val musicVolume: Float = 0.28f,
    val originalVolume: Float = 1f,
    val muteOriginal: Boolean = false,
    val outputPath: String
)

/**
 * Bộ dựng hình **native** — thay thế hoàn toàn ffmpeg cho các việc thường gặp.
 *
 * Vì sao phải có lớp này: `RenderPipeline` cũ chỉ *ghép* được các clip cùng kích thước
 * (MediaMuxer copy sample). Clip khác kích thước / cần đổi tốc độ / cần chữ overlay là
 * nó `throw` và bắt người dùng "cài plugin ffmpeg" — đó chính là lỗi "làm video nó cứ bị lỗi"
 * mà người dùng báo.
 *
 * Đường đi: `MediaCodec` decode → `SurfaceTexture` (GL_TEXTURE_EXTERNAL_OES) → shader
 * scale-cover + xoay theo `KEY_ROTATION` + vẽ chữ → `MediaCodec` encode H.264
 * (`COLOR_FormatSurface`) → `MediaMuxer`. Toàn bộ chạy trên GPU nên nhanh hơn cả ffmpeg
 * phần mềm trên máy không có ffmpeg.
 *
 * Đổi tốc độ làm bằng cách **dời PTS** khi swap buffer (`eglPresentationTimeANDROID`),
 * nên không phải decode lại và không bị mất khung hình.
 */
class VideoCompositor {

    fun render(request: CompositeRequest, onProgress: (Float) -> Unit = {}): File {
        require(request.clips.isNotEmpty()) { "Không có clip nào để dựng" }
        val outW = (request.width / 2) * 2
        val outH = (request.height / 2) * 2
        val fps = request.fps.coerceIn(24, 60)

        val work = File(request.outputPath).parentFile ?: File(".")
        work.mkdirs()
        val videoOnly = File(work, "comp_video_${System.currentTimeMillis()}.mp4")

        val totalUs = request.clips.sumOf { clip ->
            val span = clipDurationUs(clip)
            (span / clip.speed.coerceIn(0.25f, 4f)).toLong()
        }.coerceAtLeast(1_000_000L)

        muxTrack = -1
        muxStarted = false
        val encoder = createEncoder(outW, outH, fps)
        val encoderSurface = encoder.createInputSurface()
        val egl = EglCore()
        val frameThread = HandlerThread("nang-gl-frame").also { it.start() }
        var oesTex = 0
        var surfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null
        var eglSurface: EGLSurface? = null
        var muxer: MediaMuxer? = null

        try {
            egl.setup()
            eglSurface = egl.createWindowSurface(encoderSurface)
            egl.makeCurrent(eglSurface)
            GLES20.glViewport(0, 0, outW, outH)

            val texId = IntArray(1)
            GLES20.glGenTextures(1, texId, 0)
            oesTex = texId[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(oesTex)
            surfaceTexture = st
            st.setOnFrameAvailableListener({ frameSignal.countDown() }, Handler(frameThread.looper))
            decoderSurface = Surface(st)

            val oesProgram = OesProgram()
            val texProgram = Texture2dProgram()
            val textCache = HashMap<String, TextTexture>()

            encoder.start()
            muxer = MediaMuxer(videoOnly.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val stMatrix = FloatArray(16)
            var timelineUs = 0L

            request.clips.forEachIndexed { index, clip ->
                val clipUs = clipDurationUs(clip)
                val speed = clip.speed.coerceIn(0.25f, 4f)
                val clipOutUs = (clipUs / speed).toLong()

                decodeAndDraw(
                    clip = clip,
                    decoderSurface = decoderSurface!!,
                    surfaceTexture = st,
                    stMatrix = stMatrix,
                    oesProgram = oesProgram,
                    texProgram = texProgram,
                    textCache = textCache,
                    request = request,
                    oesTex = oesTex,
                    outW = outW,
                    outH = outH,
                    timelineStartUs = timelineUs,
                    clipOutUs = clipOutUs,
                    speed = speed,
                    encoder = encoder,
                    muxer = muxer!!,
                    egl = egl,
                    eglSurface = eglSurface!!,
                    totalUs = totalUs,
                    onProgress = onProgress
                )
                timelineUs += clipOutUs
                onProgress((0.05f + 0.80f * (index + 1) / request.clips.size).coerceIn(0f, 0.86f))
            }

            // Đẩy nốt các khung hình còn kẹt trong encoder.
            drainEncoder(encoder, muxer!!, endOfStream = true)

            onProgress(0.88f)
            return finishWithAudio(request, videoOnly, totalUs / 1000L, onProgress)
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { decoderSurface?.release() }
            runCatching { surfaceTexture?.release() }
            if (oesTex != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(oesTex), 0) }
            runCatching { eglSurface?.let { egl.releaseSurface(it) } }
            runCatching { egl.release() }
            runCatching { frameThread.quitSafely() }
            if (videoOnly.exists() && !request.outputPath.endsWith(videoOnly.name)) videoOnly.delete()
        }
    }

    // ------------------------------------------------------------------ per clip

    private fun decodeAndDraw(
        clip: CompositeClip,
        decoderSurface: Surface,
        surfaceTexture: SurfaceTexture,
        stMatrix: FloatArray,
        oesProgram: OesProgram,
        texProgram: Texture2dProgram,
        textCache: HashMap<String, TextTexture>,
        request: CompositeRequest,
        oesTex: Int,
        outW: Int,
        outH: Int,
        timelineStartUs: Long,
        clipOutUs: Long,
        speed: Float,
        encoder: MediaCodec,
        muxer: MediaMuxer,
        egl: EglCore,
        eglSurface: EGLSurface,
        totalUs: Long,
        onProgress: (Float) -> Unit
    ) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(clip.path)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) throw VideoEngineException("'${File(clip.path).name}' không có hình")

            val srcW = format.getIntOr(MediaFormat.KEY_WIDTH, outW)
            val srcH = format.getIntOr(MediaFormat.KEY_HEIGHT, outH)
            val rotation = if (clip.rotationDeg != 0) clip.rotationDeg else format.getIntOr("rotation-degrees", 0)

            // Kích thước hiển thị thật (điện thoại quay dọc lưu file ngang + rotation).
            val swap = rotation == 90 || rotation == 270
            val effW = if (swap) srcH else srcW
            val effH = if (swap) srcW else srcH

            val mime = format.getString(MediaFormat.KEY_MIME) ?: "video/avc"
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, decoderSurface, null, 0)
            decoder.start()

            val startUs = clip.startMs * 1000
            val endUs = if (clip.endMs > clip.startMs) clip.endMs * 1000 else Long.MAX_VALUE
            extractor.selectTrack(trackIndex)
            if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sawFrame = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        val sampleTime = extractor.sampleTime
                        val size = if (buf == null) -1 else extractor.readSampleData(buf, 0)
                        if (size < 0 || sampleTime > endUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, sampleTime.coerceAtLeast(0), 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    outIdx < 0 -> Unit
                    else -> {
                        val pts = info.presentationTimeUs
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val keep = pts >= startUs && pts <= endUs && !eos
                        if (keep) {
                            frameSignal = CountDownLatch(1)
                            decoder.releaseOutputBuffer(outIdx, true)
                            awaitFrame()
                            surfaceTexture.updateTexImage()
                            surfaceTexture.getTransformMatrix(stMatrix)

                            val timelineUs = timelineStartUs + (((pts - startUs).coerceAtLeast(0)) / speed).toLong()

                            GLES20.glClearColor(0f, 0f, 0f, 1f)
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                            drawVideo(oesProgram, oesTex, stMatrix, effW, effH, outW, outH, rotation)
                            drawOverlays(texProgram, textCache, request.overlays, timelineUs, outW, outH)

                            egl.setPresentationTime(eglSurface, timelineUs * 1000L)
                            egl.swap(eglSurface)
                            drainEncoder(encoder, muxer, endOfStream = false)
                            sawFrame = true
                            onProgress((0.05f + 0.80f * (timelineUs.toFloat() / totalUs)).coerceIn(0f, 0.86f))
                        } else {
                            decoder.releaseOutputBuffer(outIdx, false)
                        }
                        if (eos) outputDone = true
                    }
                }
            }
            if (!sawFrame) {
                // Clip quá ngắn / seek trượt: đẩy một khung đen để timeline không bị hụt.
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                egl.setPresentationTime(eglSurface, timelineStartUs * 1000L)
                egl.swap(eglSurface)
                drainEncoder(encoder, muxer, endOfStream = false)
            }
            // Giữ đúng độ dài timeline kể cả khi decoder nhả thiếu khung cuối.
            val tailUs = timelineStartUs + clipOutUs
            if (sawFrame) {
                egl.setPresentationTime(eglSurface, tailUs * 1000L)
                egl.swap(eglSurface)
                drainEncoder(encoder, muxer, endOfStream = false)
            }
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun clipDurationUs(clip: CompositeClip): Long {
        val end = if (clip.endMs > clip.startMs) clip.endMs else MediaProbe.probe(clip.path).durationMs
        return ((end - clip.startMs).coerceAtLeast(200L)) * 1000L
    }

    // ------------------------------------------------------------------ drawing

    private fun drawVideo(
        program: OesProgram,
        textureId: Int,
        stMatrix: FloatArray,
        effW: Int,
        effH: Int,
        outW: Int,
        outH: Int,
        rotation: Int
    ) {
        val srcAspect = if (effH == 0) 1f else effW.toFloat() / effH
        val dstAspect = outW.toFloat() / outH
        var sx = 1f
        var sy = 1f
        if (srcAspect > dstAspect) sx = dstAspect / srcAspect else sy = srcAspect / dstAspect

        val scale = scaleMatrix(sx, sy)
        val rot = rotationMatrix(-rotation.toFloat())
        val matrix = mul4(mul4(stMatrix, rot), scale)

        program.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(program.uTexture, 0)
        GLES20.glUniformMatrix4fv(program.uTexMatrix, 1, false, matrix, 0)

        GLES20.glEnableVertexAttribArray(program.aPosition)
        GLES20.glVertexAttribPointer(program.aPosition, 2, GLES20.GL_FLOAT, false, 0, QUAD_POS)
        GLES20.glEnableVertexAttribArray(program.aTexCoord)
        GLES20.glVertexAttribPointer(program.aTexCoord, 2, GLES20.GL_FLOAT, false, 0, QUAD_TEX)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(program.aPosition)
        GLES20.glDisableVertexAttribArray(program.aTexCoord)
    }

    private fun drawOverlays(
        program: Texture2dProgram,
        cache: HashMap<String, TextTexture>,
        overlays: List<CompositeOverlay>,
        timelineUs: Long,
        outW: Int,
        outH: Int
    ) {
        if (overlays.isEmpty()) return
        val ms = timelineUs / 1000
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        try {
            overlays.forEach { ov ->
                if (ms < ov.startMs || ms > ov.endMs) return@forEach
                if (ov.text.isBlank()) return@forEach
                val key = "${ov.text}|${ov.fontSize}|${ov.color}|${ov.outlineColor}|${ov.bold}|${ov.boxColor}"
                val tex = cache.getOrPut(key) {
                    val bmp = rasterize(ov, outW)
                    TextTexture(bmp.width, bmp.height, uploadBitmap(bmp))
                }
                if (tex.width <= 1 || tex.height <= 1) return@forEach

                val elapsed = ms - ov.startMs
                val remaining = ov.endMs - ms
                var alpha = 1f
                var scale = 1f
                when (ov.animation.lowercase()) {
                    "fade" -> {
                        alpha = min(1f, elapsed / 220f).coerceAtLeast(0f)
                        if (remaining < 220) alpha = min(alpha, (remaining / 220f).coerceAtLeast(0f))
                    }

                    "pop" -> {
                        val t = (elapsed / 260f).coerceIn(0f, 1f)
                        scale = 0.72f + 0.28f * t + 0.06f * sin(t * Math.PI).toFloat()
                        if (remaining < 200) alpha = (remaining / 200f).coerceAtLeast(0f)
                    }

                    "slide_up" -> {
                        val t = (elapsed / 260f).coerceIn(0f, 1f)
                        alpha = t
                        scale = 1f
                    }

                    else -> Unit
                }
                if (alpha <= 0.01f) return@forEach

                val wNdc = 2f * tex.width / outW * scale
                val hNdc = 2f * tex.height / outH * scale
                val (cx, cy) = anchor(ov.position, outW, outH, tex.width, tex.height)
                val x0 = cx - wNdc / 2f
                val x1 = cx + wNdc / 2f
                val y0 = cy - hNdc / 2f
                val y1 = cy + hNdc / 2f

                val verts = floatArrayOf(
                    x0, y0, x1, y0, x0, y1, x1, y1
                )
                val texCoords = floatArrayOf(
                    0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f
                )

                program.use()
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex.id)
                GLES20.glUniform1i(program.uTexture, 0)
                GLES20.glUniform1f(program.uAlpha, alpha)
                GLES20.glEnableVertexAttribArray(program.aPosition)
                GLES20.glVertexAttribPointer(program.aPosition, 2, GLES20.GL_FLOAT, false, 0, toBuffer(verts))
                GLES20.glEnableVertexAttribArray(program.aTexCoord)
                GLES20.glVertexAttribPointer(program.aTexCoord, 2, GLES20.GL_FLOAT, false, 0, toBuffer(texCoords))
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisableVertexAttribArray(program.aPosition)
                GLES20.glDisableVertexAttribArray(program.aTexCoord)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            }
        } finally {
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }

    /** Trả về tâm (NDC) của hộp chữ theo `position`. */
    private fun anchor(position: String, outW: Int, outH: Int, bw: Int, bh: Int): Pair<Float, Float> {
        val mx = 2f * (outW * 0.06f) / outW
        val my = 2f * (outH * 0.08f) / outH
        val wNdc = 2f * bw / outW
        val hNdc = 2f * bh / outH
        val left = -1f + mx + wNdc / 2f
        val right = 1f - mx - wNdc / 2f
        val bottom = -1f + my + hNdc / 2f
        val top = 1f - my - hNdc / 2f
        return when (position.lowercase()) {
            "top" -> 0f to top
            "bottom" -> 0f to bottom
            "top_left" -> left to top
            "top_right" -> right to top
            "bottom_left" -> left to bottom
            "bottom_right" -> right to bottom
            "center" -> 0f to 0f
            else -> 0f to 0f
        }
    }

    private fun rasterize(ov: CompositeOverlay, outW: Int): Bitmap {
        val size = (ov.fontSize.coerceIn(16, 200) * outW / 1080f).coerceAtLeast(14f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = Typeface.create(Typeface.DEFAULT, if (ov.bold) Typeface.BOLD else Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            color = parseColor(ov.color, Color.WHITE)
            if (ov.bold) {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, size * 0.10f)
                strokeJoin = Paint.Join.ROUND
            }
        }
        val lines = ov.text.split("\n")
        val pad = (size * 0.35f).toInt().coerceAtLeast(8)
        val lineH = (size * 1.28f)
        val maxW = lines.maxOf { paint.measureText(it) }
        val w = (maxW + pad * 2).toInt().coerceAtLeast(1)
        val h = (lineH * lines.size + pad * 2).toInt().coerceAtLeast(1)
        if (w <= 1 || h <= 1) return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        ov.boxColor?.let { box ->
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = parseColor(box, Color.TRANSPARENT) }
            val r = size * 0.3f
            canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, boxPaint)
        }
        val outline = parseColor(ov.outlineColor, Color.BLACK)
        lines.forEachIndexed { i, line ->
            val baseline = pad + lineH * i + size
            if (ov.bold) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = max(2f, size * 0.10f)
                paint.color = outline
                canvas.drawText(line, w / 2f, baseline, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = parseColor(ov.color, Color.WHITE)
            canvas.drawText(line, w / 2f, baseline, paint)
        }
        return bmp
    }

    private fun parseColor(raw: String, fallback: Int): Int = runCatching { Color.parseColor(raw) }.getOrDefault(fallback)

    private fun uploadBitmap(bmp: Bitmap): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        return ids[0]
    }

    // ------------------------------------------------------------------ encoder

    private var muxTrack = -1
    private var muxStarted = false

    private fun createEncoder(width: Int, height: Int, fps: Int): MediaCodec {
        val bitrate = (width.toLong() * height * fps * 0.14).toInt().coerceIn(2_000_000, 24_000_000)
        fun format(w: Int, h: Int) = MediaFormat.createVideoFormat(MIME, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        }
        val codec = MediaCodec.createEncoderByType(MIME)
        try {
            codec.configure(format(width, height), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            // Một số encoder phần cứng đòi kích thước chia hết cho 16.
            runCatching { codec.release() }
            val w = ((width + 15) / 16) * 16
            val h = ((height + 15) / 16) * 16
            val retry = MediaCodec.createEncoderByType(MIME)
            retry.configure(format(w, h), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            return retry
        }
        return codec
    }

    private fun drainEncoder(encoder: MediaCodec, muxer: MediaMuxer, endOfStream: Boolean) {
        if (endOfStream) encoder.signalEndOfInputStream()
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIdx = encoder.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return else continue

                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxStarted) {
                        muxTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxStarted = true
                    }
                }

                outIdx >= 0 -> {
                    val buf = encoder.getOutputBuffer(outIdx)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buf != null && info.size > 0 && !isConfig && muxStarted) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(muxTrack, buf, info)
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    encoder.releaseOutputBuffer(outIdx, false)
                    if (eos) return
                }
            }
        }
    }

    // ------------------------------------------------------------------ audio + publish

    private fun finishWithAudio(
        request: CompositeRequest,
        videoOnly: File,
        totalMs: Long,
        onProgress: (Float) -> Unit
    ): File {
        val out = File(request.outputPath)
        out.parentFile?.mkdirs()

        val tracks = ArrayList<AudioTrackSpec>()
        var offset = 0L
        if (!request.muteOriginal && request.originalVolume > 0.001f) {
            request.clips.forEach { clip ->
                val span = if (clip.endMs > clip.startMs) clip.endMs - clip.startMs
                else MediaProbe.probe(clip.path).durationMs - clip.startMs
                tracks.add(
                    AudioTrackSpec(
                        path = clip.path,
                        atMs = offset,
                        startMs = clip.startMs,
                        endMs = clip.endMs,
                        volume = request.originalVolume * clip.volume,
                        speed = clip.speed.coerceIn(0.25f, 4f)
                    )
                )
                offset += (span / clip.speed.coerceIn(0.25f, 4f)).toLong().coerceAtLeast(1)
            }
        }
        request.musicPath?.takeIf { File(it).exists() }?.let {
            tracks.add(AudioTrackSpec(path = it, atMs = 0, volume = request.musicVolume, loop = true))
        }

        if (tracks.isEmpty()) {
            videoOnly.copyTo(out, overwrite = true)
            onProgress(1f)
            return out
        }

        val aac = File(out.parentFile ?: File("."), "comp_audio_${System.currentTimeMillis()}.m4a")
        val mixed = runCatching {
            AudioMixer().mix(tracks, totalMs.coerceAtLeast(500), aac.absolutePath) { f ->
                onProgress((0.88f + 0.08f * f).coerceIn(0f, 0.97f))
            }
        }.getOrDefault(false)

        if (!mixed || !aac.exists() || aac.length() < 1024) {
            aac.delete()
            videoOnly.copyTo(out, overwrite = true)
            onProgress(1f)
            return out
        }

        val ok = runCatching {
            NativeVideoEngine().muxAudio(
                videoPath = videoOnly.absolutePath,
                audioPath = aac.absolutePath,
                out = out.absolutePath,
                muteOriginal = true,
                maxDurationMs = totalMs
            )
            true
        }.getOrDefault(false)

        aac.delete()
        if (!ok || !out.exists() || out.length() < 4096) {
            videoOnly.copyTo(out, overwrite = true)
        }
        onProgress(1f)
        return out
    }

    // ------------------------------------------------------------------ GL plumbing

    private class TextTexture(val width: Int, val height: Int, val id: Int)

    private class OesProgram {
        val program = GlUtil.createProgram(VERTEX_SHADER, FRAGMENT_OES)
        val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        val aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        val uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
        val uTexture = GLES20.glGetUniformLocation(program, "uTexture")

        fun use() = GLES20.glUseProgram(program)
    }

    private class Texture2dProgram {
        val program = GlUtil.createProgram(VERTEX_SHADER_2D, FRAGMENT_2D)
        val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        val aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        val uTexture = GLES20.glGetUniformLocation(program, "uTexture")
        val uAlpha = GLES20.glGetUniformLocation(program, "uAlpha")

        fun use() = GLES20.glUseProgram(program)
    }

    private class EglCore {
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var config: EGLConfig? = null

        fun setup() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != EGL14.EGL_NO_DISPLAY) { "Không lấy được EGL display" }
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize thất bại" }
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
            val cfgs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val chosen = EGL14.eglChooseConfig(display, attribs, 0, cfgs, 0, 1, count, 0)
            check(chosen && count[0] > 0 && cfgs[0] != null) { "Không có EGL config phù hợp" }
            config = cfgs[0]
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext thất bại" }
        }

        fun createWindowSurface(surface: Surface): EGLSurface {
            val s = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(s != null && s != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface thất bại" }
            return s
        }

        fun makeCurrent(surface: EGLSurface) {
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent thất bại" }
        }

        fun setPresentationTime(surface: EGLSurface, ns: Long) {
            EGLExt.eglPresentationTimeANDROID(display, surface, ns)
        }

        fun swap(surface: EGLSurface): Boolean = EGL14.eglSwapBuffers(display, surface)

        fun releaseSurface(surface: EGLSurface) {
            EGL14.eglDestroySurface(display, surface)
        }

        fun release() {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
            display = EGL14.EGL_NO_DISPLAY
            context = EGL14.EGL_NO_CONTEXT
        }
    }

    private object GlUtil {
        fun createProgram(vertex: String, fragment: String): Int {
            val v = compile(GLES20.GL_VERTEX_SHADER, vertex)
            val f = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, v)
            GLES20.glAttachShader(p, f)
            GLES20.glLinkProgram(p)
            val status = IntArray(1)
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] != GLES20.GL_TRUE) {
                val log = GLES20.glGetProgramInfoLog(p)
                GLES20.glDeleteProgram(p)
                throw VideoEngineException("Không link được shader: $log")
            }
            GLES20.glDeleteShader(v)
            GLES20.glDeleteShader(f)
            return p
        }

        private fun compile(type: Int, source: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, source)
            GLES20.glCompileShader(s)
            val status = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] != GLES20.GL_TRUE) {
                val log = GLES20.glGetShaderInfoLog(s)
                GLES20.glDeleteShader(s)
                throw VideoEngineException("Không biên dịch được shader: $log")
            }
            return s
        }
    }

    companion object {
        private const val MIME = "video/avc"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        @Volatile
        private var frameSignal = CountDownLatch(1)

        private fun awaitFrame(timeoutMs: Long = 4000) {
            if (!frameSignal.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                throw VideoEngineException("Bộ giải mã không nhả khung hình (quá ${timeoutMs}ms)")
            }
        }

        private val QUAD_POS: FloatBuffer = toBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val QUAD_TEX: FloatBuffer = toBuffer(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        private fun toBuffer(data: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(data)
                position(0)
            }

        /** Nhân ma trận 4x4 column-major: trả về a × b. */
        private fun mul4(a: FloatArray, b: FloatArray): FloatArray {
            val r = FloatArray(16)
            for (c in 0 until 4) {
                for (row in 0 until 4) {
                    var sum = 0f
                    for (k in 0 until 4) sum += a[k * 4 + row] * b[c * 4 + k]
                    r[c * 4 + row] = sum
                }
            }
            return r
        }

        /** Xoay quanh tâm (0.5, 0.5) trong không gian texcoord. */
        private fun rotationMatrix(deg: Float): FloatArray {
            val rad = Math.toRadians(deg.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            return floatArrayOf(
                c, s, 0f, 0f,
                -s, c, 0f, 0f,
                0f, 0f, 1f, 0f,
                0.5f - 0.5f * c + 0.5f * s, 0.5f - 0.5f * s - 0.5f * c, 0f, 1f
            )
        }

        private fun scaleMatrix(sx: Float, sy: Float): FloatArray = floatArrayOf(
            sx, 0f, 0f, 0f,
            0f, sy, 0f, 0f,
            0f, 0f, 1f, 0f,
            0.5f - 0.5f * sx, 0.5f - 0.5f * sy, 0f, 1f
        )

        private fun MediaFormat.getIntOr(key: String, def: Int): Int =
            if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(def) else def

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_OES = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """

        private const val VERTEX_SHADER_2D = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """

        private const val FRAGMENT_2D = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform float uAlpha;
            void main() {
                vec4 c = texture2D(uTexture, vTexCoord);
                gl_FragColor = c * uAlpha;
            }
        """
    }
}
