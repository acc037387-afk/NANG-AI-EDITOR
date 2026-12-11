package vn.nang.aieditor.style

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Base64
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Capabilities
import vn.nang.aieditor.editor.MediaProbe
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Học phong cách từ video mẫu — phần "nó học theo như thế" trong video TikTok.
 *
 * Có **hai tầng**, cố tình tách rời:
 *
 * 1. **Đo thật bằng máy** (`measure`) — không cần mạng, không cần model.
 *    Lấy khung hình mỗi 200ms, thu nhỏ 64×64, tính độ lệch sáng trung bình giữa hai khung
 *    liên tiếp. Chỗ lệch vọt lên so với trung bình + 2 độ lệch chuẩn chính là **điểm cắt**.
 *    Từ đó suy ra nhịp cắt trung bình và độ "nhảy" của nhịp. Đây là thứ chính xác nhất,
 *    vì nhịp cắt là đặc trưng mạnh nhất của video ngắn.
 *
 * 2. **Nhìn bằng model** (`analyzeWithVision`) — chỉ để đọc những thứ máy không đo được:
 *    có chữ overlay không, chữ nằm đâu, animation gì, màu chủ đạo, phụ đề kiểu gì.
 *    Không có API key thì bỏ qua, phong cách vẫn dùng được.
 */
class StyleLearner(private val router: AiRouter) {

    data class Measure(
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val hasAudio: Boolean,
        val cutsMs: List<Long>,
        val meanShotSec: Float,
        val varianceSec: Float,
        val frameCount: Int
    )

    /**
     * @param onProgress (phần trăm, mô tả bước)
     */
    suspend fun learn(
        samplePaths: List<String>,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): StyleProfile {
        require(samplePaths.isNotEmpty()) { "Hãy chọn ít nhất một video mẫu" }

        var profile: StyleProfile? = null
        val notes = ArrayList<String>()

        samplePaths.forEachIndexed { index, path ->
            val base = 0.05f + 0.55f * index / samplePaths.size
            onProgress(base, "Đo nhịp cắt mẫu ${index + 1}/${samplePaths.size}")
            val measure = runCatching { measure(path) }.getOrNull()
            if (measure == null) {
                notes.add("Không đọc được mẫu '${File(path).name}' – bỏ qua.")
                return@forEachIndexed
            }
            notes.add(
                "Mẫu ${File(path).name}: ${measure.cutsMs.size} điểm cắt, nhịp ${"%.1f".format(measure.meanShotSec)}s"
            )
            val fromMeasure = fromMeasure(measure, File(path).nameWithoutExtension)
            profile = profile?.merge(fromMeasure, weight = 1f) ?: fromMeasure
        }

        val measured = profile ?: StyleProfile.default()

        // Tầng 2: model nhìn ảnh mẫu đầu tiên. Lỗi mạng ⇒ vẫn dùng kết quả đo được.
        onProgress(0.68f, "Cho AI xem khung hình mẫu")
        val vision = runCatching { analyzeWithVision(samplePaths.first()) }.getOrNull()
        val merged = if (vision != null) measured.merge(vision, weight = 1.5f) else measured

        onProgress(1f, "Đã học xong phong cách")
        return merged.copy(
            notes = (notes + merged.notes).distinct().take(12),
            samples = samplePaths.size
        )
    }

    // ------------------------------------------------------------------ đo bằng máy

    fun measure(path: String): Measure {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val t = width
                width = height
                height = t
            }
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null
            if (duration <= 0L) throw IllegalArgumentException("Video mẫu không có thời lượng")

            val stepMs = STEP_MS
            val frames = ArrayList<IntArray>()
            val times = ArrayList<Long>()
            var t = 0L
            while (t < duration) {
                val bmp = grabFrame(retriever, t * 1000)
                if (bmp != null) {
                    frames.add(luma(bmp))
                    times.add(t)
                }
                t += stepMs
            }
            if (frames.size < 4) throw IllegalArgumentException("Không lấy được đủ khung hình mẫu")

            val diffs = ArrayList<Float>(frames.size - 1)
            for (i in 1 until frames.size) diffs.add(meanAbsDiff(frames[i - 1], frames[i]))

            val mean = diffs.average().toFloat()
            val std = sqrt(diffs.sumOf { ((it - mean) * (it - mean)).toDouble() } / diffs.size).toFloat()
            val threshold = maxOf(mean + 2f * std, mean * 1.8f, 6f)

            val cuts = ArrayList<Long>()
            diffs.forEachIndexed { i, d ->
                if (d > threshold) {
                    // Điểm cắt nằm giữa hai khung ⇒ lấy mốc khung sau.
                    cuts.add(times[i + 1])
                }
            }

            val bounds = ArrayList<Long>()
            bounds.add(0L)
            bounds.addAll(cuts)
            bounds.add(duration)
            val shots = (1 until bounds.size).map { bounds[it] - bounds[it - 1] }
                .filter { it > 80L }
                .map { it / 1000f }
            val shotMean = if (shots.isEmpty()) duration / 1000f else shots.average().toFloat()
            val shotVar = if (shots.size < 2) 0.4f else
                sqrt(shots.sumOf { ((it - shotMean) * (it - shotMean)).toDouble() } / shots.size).toFloat()

            return Measure(
                durationMs = duration,
                width = width,
                height = height,
                hasAudio = hasAudio,
                cutsMs = cuts,
                meanShotSec = shotMean.coerceIn(0.4f, 12f),
                varianceSec = shotVar.coerceIn(0f, 6f),
                frameCount = frames.size
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun grabFrame(retriever: MediaMetadataRetriever, timeUs: Long): Bitmap? = runCatching {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, THUMB, THUMB)
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?.let { Bitmap.createScaledBitmap(it, THUMB, THUMB, true) }
        }
        raw
    }.getOrNull()

    private fun luma(bmp: Bitmap): IntArray {
        val scaled = if (bmp.width == THUMB && bmp.height == THUMB) bmp
        else Bitmap.createScaledBitmap(bmp, THUMB, THUMB, true)
        val pixels = IntArray(THUMB * THUMB)
        scaled.getPixels(pixels, 0, THUMB, 0, 0, THUMB, THUMB)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            out[i] = ((Color.red(c) * 77 + Color.green(c) * 150 + Color.blue(c) * 29) shr 8)
        }
        if (scaled !== bmp) scaled.recycle()
        return out
    }

    private fun meanAbsDiff(a: IntArray, b: IntArray): Float {
        var sum = 0L
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum.toFloat() / a.size
    }

    /** Suy phong cách chỉ từ số đo — không cần mạng. */
    private fun fromMeasure(m: Measure, name: String): StyleProfile {
        val fast = m.meanShotSec < 1.6f
        val vertical = m.height >= m.width
        return StyleProfile(
            name = if (name.isBlank()) "Phong cách NANG" else "Học từ $name",
            cutRhythmSec = m.meanShotSec,
            cutVarianceSec = m.varianceSec,
            hookSec = min(3f, m.meanShotSec * 1.6f).coerceIn(1f, 5f),
            hookStyle = if (fast) "text" else "question",
            overlayDensity = if (fast) 1.6f else 0.7f,
            overlayPosition = "center",
            overlayFontSize = 62,
            overlayColor = "#FFFFFF",
            overlayOutline = "#000000",
            overlayAnimation = if (fast) "pop" else "fade",
            subtitleStyle = "bold_center",
            musicVolume = 0.30f,
            originalVolume = if (m.hasAudio) 1f else 1f,
            transition = if (m.varianceSec > 1.2f) "zoom" else "cut",
            colorGrade = "none",
            aspectRatio = if (vertical) "9:16" else "16:9",
            fps = 30,
            notes = listOf(
                "Đo được ${m.cutsMs.size} điểm cắt trong ${m.durationMs / 1000}s " +
                    "(${m.frameCount} khung phân tích)"
            ),
            samples = 1
        )
    }

    // ------------------------------------------------------------------ nhìn bằng model

    private suspend fun analyzeWithVision(path: String): StyleProfile? {
        if (router.available().isEmpty()) return null
        val retriever = MediaMetadataRetriever()
        val montage = try {
            retriever.setDataSource(path)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return null
            val picks = listOf(0.08, 0.35, 0.65, 0.9).map { (duration * it).toLong() }
            val bitmaps = picks.mapNotNull { grabFrame(retriever, it * 1000) }
            if (bitmaps.isEmpty()) return null
            buildMontage(bitmaps)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        } ?: return null

        val base64 = try {
            val out = ByteArrayOutputStream()
            montage.compress(Bitmap.CompressFormat.JPEG, 72, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            montage.recycle()
        }

        val prompt = buildString {
            appendLine("Đây là 4 khung hình ghép ngang của MỘT video mẫu (trái → phải theo thời gian).")
            appendLine("Hãy phân tích phong cách dựng và trả về DUY NHẤT một JSON, không giải thích:")
            appendLine(
                """
                {
                  "hook_style": "text|question|zoom|none",
                  "overlay_position": "top|center|bottom|top_left|bottom_left|top_right|bottom_right",
                  "overlay_font_size": 20-140,
                  "overlay_color": "#RRGGBB",
                  "overlay_outline": "#RRGGBB",
                  "overlay_animation": "fade|pop|slide_up|none",
                  "overlay_density": 0.0-5.0,
                  "subtitle_style": "bold_center|bottom_bar|none",
                  "music_volume": 0.0-1.0,
                  "transition": "cut|fade|zoom",
                  "color_grade": "none|warm|cool|punchy",
                  "aspect_ratio": "9:16|16:9|1:1|4:5"
                }
                """.trimIndent()
            )
            appendLine("overlay_density = số lớp chữ/10 giây. Nếu không có chữ thì 0 và animation \"none\".")
        }

        val raw = runCatching { router.see(Capabilities.VISION, prompt, base64) }.getOrNull() ?: return null
        val json = runCatching { StyleProfile.extractJson(raw) }.getOrNull() ?: return null
        val parsed = runCatching { StyleProfile.fromJson(json) }.getOrNull() ?: return null
        // Chỉ tin phần "nhìn thấy"; nhịp cắt đã đo chính xác hơn bằng frame-diff.
        return parsed.copy(
            cutRhythmSec = 2.2f,
            cutVarianceSec = 0.7f,
            notes = listOf("AI nhìn mẫu: overlay ${parsed.overlayPosition}, hiệu ứng ${parsed.overlayAnimation}"),
            samples = 1
        )
    }

    private fun buildMontage(frames: List<Bitmap>): Bitmap {
        val cellW = 360
        val cellH = 640
        val out = Bitmap.createBitmap(cellW * frames.size, cellH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        frames.forEachIndexed { i, bmp ->
            val scale = min(cellW.toFloat() / bmp.width, cellH.toFloat() / bmp.height)
            val w = (bmp.width * scale).toInt()
            val h = (bmp.height * scale).toInt()
            val left = i * cellW + (cellW - w) / 2
            val top = (cellH - h) / 2
            canvas.drawBitmap(bmp, null, android.graphics.Rect(left, top, left + w, top + h), null)
        }
        return out
    }

    companion object {
        private const val THUMB = 64
        private const val STEP_MS = 200L
    }
}
