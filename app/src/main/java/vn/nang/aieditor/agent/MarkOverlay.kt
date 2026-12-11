package vn.nang.aieditor.agent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface

/**
 * SET-OF-MARK — vẽ số hiệu lên ảnh chụp màn hình.
 *
 * LỖI O (bản 1.4.x): agent gửi cho model một ảnh JPEG **trơn**. Model nhìn thấy nút
 * "Xuất" nhưng không biết nút đó nằm ở toạ độ nào, còn danh sách node thì lại đánh số
 * #1..#N theo một thứ tự model không nhìn thấy. Hai nguồn thông tin rời rạc nhau nên
 * model đoán mò → bấm sai → màn hình không đổi → hết bước.
 *
 * Cách chữa (đúng như các bài về "Set-of-Mark prompting"): vẽ **chính những số hiệu đó**
 * lên ảnh, kèm lưới toạ độ có nhãn số. Model nhìn ảnh là thấy "ô số 7 nằm ở đây", và
 * câu trả lời `{"action":"tap","id":7}` trỏ đúng vào một điểm ảnh có thật.
 *
 * Ba lớp vẽ, từ dưới lên:
 *   1. Lưới toạ độ — mỗi ~1/8 màn hình, nhãn ghi toạ độ THẬT của thiết bị (không phải
 *      toạ độ ảnh đã thu nhỏ), để model trả `tap_xy` là dùng được ngay.
 *   2. Khung từng phần tử + huy hiệu số hiệu ở góc trên-trái.
 *   3. Vạch chéo cho phần tử bị TẮT (enabled = false) để model không bấm vào.
 */
object MarkOverlay {

    private const val GRID_DIVISIONS = 8

    private val boxStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#FF2D9CFF")
    }
    private val boxStrokeDisabled = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#FF8A8A8A")
    }
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E62D9CFF")
    }
    private val badgeFillDisabled = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E68A8A8A")
    }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val gridLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.parseColor("#66FFFFFF")
    }
    private val gridText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCFFFFFF")
        textSize = 22f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        setShadowLayer(3f, 0f, 0f, Color.BLACK)
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#B3FF5252")
    }

    /**
     * Vẽ số hiệu + lưới lên [bitmap] (bitmap đã được thu nhỏ từ màn hình thật).
     *
     * @param screenW/screenH kích thước THẬT của màn hình thiết bị — dùng để quy đổi
     *        toạ độ node sang toạ độ ảnh và để ghi nhãn lưới bằng toạ độ thật.
     * @param marks danh sách phần tử cần đánh dấu (thường là [UiSnapshot.elements]).
     * @return chính [bitmap] (vẽ tại chỗ) để khỏi tốn bộ nhớ.
     */
    fun draw(
        bitmap: Bitmap,
        screenW: Int,
        screenH: Int,
        marks: List<UiElement>
    ): Bitmap {
        if (screenW <= 0 || screenH <= 0) return bitmap
        val canvas = Canvas(bitmap)
        val sx = bitmap.width.toFloat() / screenW
        val sy = bitmap.height.toFloat() / screenH

        drawGrid(canvas, bitmap.width, bitmap.height, screenW, screenH)

        // Phần tử nhỏ / nằm ngoài màn hình thì bỏ — vẽ vào chỉ rối ảnh.
        val visible = marks.filter { it.hasArea && it.right > 0 && it.bottom > 0 &&
            it.left < screenW && it.top < screenH }

        // Vẽ khung trước, huy hiệu sau, để huy hiệu không bị khung khác đè lên.
        for (el in visible) {
            val r = RectF(el.left * sx, el.top * sy, el.right * sx, el.bottom * sy)
            val paint = if (el.enabled) boxStroke else boxStrokeDisabled
            canvas.drawRect(r, paint)
            if (!el.enabled) {
                canvas.drawLine(r.left, r.top, r.right, r.bottom, crossPaint)
                canvas.drawLine(r.right, r.top, r.left, r.bottom, crossPaint)
            }
        }
        for (el in visible) {
            val x = (el.left * sx).coerceAtLeast(0f)
            val y = (el.top * sy).coerceAtLeast(0f)
            drawBadge(canvas, x, y, el.id.toString(), el.enabled, bitmap.width, bitmap.height)
        }
        return bitmap
    }

    /** Lưới toạ độ + nhãn. Nhãn ghi toạ độ THẬT để model trả `tap_xy` dùng được ngay. */
    private fun drawGrid(canvas: Canvas, w: Int, h: Int, screenW: Int, screenH: Int) {
        for (i in 1 until GRID_DIVISIONS) {
            val fx = w * i / GRID_DIVISIONS
            val fy = h * i / GRID_DIVISIONS
            canvas.drawLine(fx.toFloat(), 0f, fx.toFloat(), h.toFloat(), gridLine)
            canvas.drawLine(0f, fy.toFloat(), w.toFloat(), fy.toFloat(), gridLine)
            val realX = screenW * i / GRID_DIVISIONS
            val realY = screenH * i / GRID_DIVISIONS
            canvas.drawText(realX.toString(), fx + 4f, 24f, gridText)
            canvas.drawText(realY.toString(), 4f, fy - 6f, gridText)
        }
        // Gốc toạ độ, để model biết (0,0) ở đâu.
        canvas.drawText("0,0", 4f, 24f, gridText)
    }

    private fun drawBadge(
        canvas: Canvas,
        x: Float,
        y: Float,
        text: String,
        enabled: Boolean,
        bmpW: Int,
        bmpH: Int
    ) {
        val pad = 6f
        val tw = badgeText.measureText(text)
        val bw = tw + pad * 2
        val bh = badgeText.textSize + pad
        // Giữ huy hiệu trong ảnh: phần tử ở sát mép phải/dưới thì kéo vào.
        val left = x.coerceIn(0f, (bmpW - bw).coerceAtLeast(0f))
        val top = y.coerceIn(0f, (bmpH - bh).coerceAtLeast(0f))
        val rect = RectF(left, top, left + bw, top + bh)
        canvas.drawRoundRect(rect, 6f, 6f, if (enabled) badgeFill else badgeFillDisabled)
        canvas.drawText(text, left + pad, top + badgeText.textSize, badgeText)
    }

    /**
     * Có nên bật Set-of-Mark không?
     *
     * Khi cây node **nghèo** (< 4 phần tử) thì gần như chắc chắn màn hình là canvas vẽ
     * tay (dòng thời gian CapCut, khung xem trước, trình soạn thảo) — lúc đó ảnh có đánh
     * số là nguồn thông tin duy nhất. Khi cây node giàu thì ảnh trơn vẫn đủ, và vẽ số
     * lên chỉ làm model phân tâm.
     */
    fun shouldMark(snapshot: UiSnapshot): Boolean = snapshot.elements.size < 4

    /** Kích thước màn hình thật, dùng khi snapshot không đọc được. */
    fun screenSizeOf(snapshot: UiSnapshot, fallbackW: Int, fallbackH: Int): Pair<Int, Int> {
        val w = if (snapshot.screenWidth > 0) snapshot.screenWidth else fallbackW
        val h = if (snapshot.screenHeight > 0) snapshot.screenHeight else fallbackH
        return w to h
    }

    /** Vùng bao của mọi phần tử — dùng để kiểm tra nhanh ảnh có "trống" không. */
    fun boundsOf(marks: List<UiElement>): Rect? {
        if (marks.isEmpty()) return null
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        for (m in marks) {
            if (!m.hasArea) continue
            l = minOf(l, m.left)
            t = minOf(t, m.top)
            r = maxOf(r, m.right)
            b = maxOf(b, m.bottom)
        }
        if (l == Int.MAX_VALUE) return null
        return Rect(l, t, r, b)
    }
}
