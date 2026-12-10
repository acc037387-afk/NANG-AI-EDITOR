package vn.nang.aieditor.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import vn.nang.aieditor.MainActivity
import vn.nang.aieditor.capcut.CapCutAccessibilityService
import vn.nang.aieditor.capcut.CapCutAgent
import vn.nang.aieditor.core.AppGraph

/**
 * BẢNG NỔI ĐIỀU KHIỂN — sống trên màn hình CapCut.
 *
 * Vì sao cần: người dùng phản ánh "bấm Chạy trên CapCut rồi rất khó thao tác".
 * Khi CapCut chiếm toàn màn hình, app NANG bị đẩy xuống nền, người dùng không còn
 * nút nào để bấm. Bảng nổi này nằm TRÊN CapCut và cho phép:
 *
 *   • Xem dòng trạng thái AI đang làm gì (CapCutAgent.lastStatus)
 *   • "Bước tiếp" — nhả cổng chờ khi bật chế độ Từng bước
 *   • "Dừng" — huỷ kịch bản đang chạy
 *   • "Đọc màn hình" — xem CapCut đang hiện những chữ gì
 *   • "Dump" — đổ cây giao diện MỌI cửa sổ ra file để chẩn đoán
 *   • "Chạm tâm" / "Vuốt ngang" / "Cuộn tool" — thao tác tay thay cho AI
 *
 * Quyền cần: SYSTEM_ALERT_WINDOW (người dùng cấp trong Cài đặt) + thông báo.
 */
class FloatingPanelService : Service() {

    companion object {
        private const val CHANNEL_ID = "nang_floating_panel"
        private const val NOTIF_ID = 0x4E41 // "NA"
        private const val PREFS = "nang_floating"
        private const val KEY_X = "panel_x"
        private const val KEY_Y = "panel_y"

        @Volatile
        var running: Boolean = false
            private set

        /** Người dùng đã cấp quyền vẽ trên app khác chưa? */
        fun canDraw(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

        /** Mở màn hình xin quyền "Hiển thị trên ứng dụng khác". */
        fun requestPermission(context: Context) {
            if (canDraw(context)) return
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        fun start(context: Context) {
            val i = Intent(context, FloatingPanelService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingPanelService::class.java))
        }
    }

    private lateinit var windowManager: WindowManager
    private var panel: View? = null
    private lateinit var params: WindowManager.LayoutParams

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var ticker: Job? = null

    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var logBox: ScrollView
    private lateinit var header: LinearLayout

    private var busy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundSafely()
        if (!canDraw(this)) {
            // Không có quyền thì không thể vẽ — tự tắt để người dùng cấp quyền rồi bật lại.
            stopSelf()
            return
        }
        buildPanel()
        running = true
        startTicker()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (panel == null && canDraw(this)) {
            buildPanel()
            running = true
            startTicker()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        ticker?.cancel()
        scope.cancel()
        panel?.let { runCatching { windowManager.removeView(it) } }
        panel = null
        super.onDestroy()
    }

    // ─────────────────────────── THÔNG BÁO ───────────────────────────

    private fun startForegroundSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Bảng điều khiển nổi",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply { description = "Điều khiển CapCut khi app NANG ở nền" }
                )
            }
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("NANG AI EDITOR — bảng nổi")
            .setContentText("Đang điều khiển CapCut")
            .setOngoing(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching { startForeground(NOTIF_ID, notif) }
    }

    // ─────────────────────────── GIAO DIỆN ───────────────────────────

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int = 14, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun buildPanel() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xF21C1B24.toInt(), 16, 0xFF3A3947.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }

        // ── Thanh tiêu đề (kéo được) ──
        header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "NANG"
            setTextColor(0xFFFFD24A.toInt())
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val grip = TextView(this).apply {
            text = "  ⠿ kéo"
            setTextColor(0xFF8B8A99.toInt())
            textSize = 11f
        }
        val close = TextView(this).apply {
            text = "  ✕"
            setTextColor(0xFF9A99A8.toInt())
            textSize = 15f
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { stopSelf() }
        }
        header.addView(title)
        header.addView(grip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(close)
        root.addView(header)

        // ── Dòng trạng thái ──
        statusView = TextView(this).apply {
            text = "Sẵn sàng"
            setTextColor(0xFFE6E5EE.toInt())
            textSize = 11.5f
            maxLines = 3
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(statusView)

        // ── Hàng nút 1: điều khiển kịch bản ──
        root.addView(row(
            button("▶ Bước tiếp", 0xFF2E7D32.toInt()) { doContinue() },
            button("■ Dừng", 0xFFB3261E.toInt()) { doCancel() }
        ))

        // ── Hàng nút 2: đọc / chẩn đoán ──
        root.addView(row(
            button("Đọc MH", 0xFF37474F.toInt()) { doReadScreen() },
            button("Dump", 0xFF37474F.toInt()) { doDump() }
        ))

        // ── Hàng nút 3: thao tác tay ──
        root.addView(row(
            button("Chạm tâm", 0xFF4A3F8F.toInt()) { doTapCenter() },
            button("Vuốt ngang", 0xFF4A3F8F.toInt()) { doSwipeHorizontal() }
        ))

        // ── Hàng nút 4: thanh công cụ ──
        root.addView(row(
            button("◀ Tool", 0xFF4A3F8F.toInt()) { doScrollToolbar(false) },
            button("Tool ▶", 0xFF4A3F8F.toInt()) { doScrollToolbar(true) }
        ))

        // ── Hộp log ──
        logView = TextView(this).apply {
            setTextColor(0xFFB9B8C6.toInt())
            textSize = 10.5f
            text = ""
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        logBox = ScrollView(this).apply {
            background = rounded(0xFF14131A.toInt(), 10)
            addView(logView)
            visibility = View.GONE
        }
        root.addView(
            logBox,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(120)
            ).apply { topMargin = dp(6) }
        )

        params = WindowManager.LayoutParams(
            dp(232),
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
            @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            x = sp.getInt(KEY_X, dp(8))
            y = sp.getInt(KEY_Y, dp(120))
        }

        attachDrag(root)

        runCatching { windowManager.addView(root, params) }
            .onFailure { stopSelf() }
        panel = root
    }

    private fun button(label: String, color: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(color, 10)
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setOnClickListener { onClick() }
        }

    private fun row(vararg views: View): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            views.forEachIndexed { i, v ->
                addView(
                    v,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { if (i > 0) marginStart = dp(6) }
                )
            }
            setPadding(0, dp(3), 0, 0)
        }

    /** Kéo bảng bằng thanh tiêu đề; thả ra thì nhớ vị trí. */
    private fun attachDrag(view: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        header.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).toInt()
                    params.y = startY + (e.rawY - downY).toInt()
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply()
                    true
                }
                else -> false
            }
        }
    }

    // ─────────────────────────── CẬP NHẬT TRẠNG THÁI ───────────────────────────

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                val svcOn = CapCutAccessibilityService.connected()
                val st = CapCutAgent.lastStatus
                val waiting = AppGraph.capcut.isWaiting
                val prefix = when {
                    !svcOn -> "⚠ Trợ năng CHƯA bật — mở Cài đặt > Trợ năng"
                    waiting -> "⏸ Đang chờ bạn bấm Bước tiếp"
                    else -> "●"
                }
                statusView.text = buildString {
                    append(prefix)
                    if (st.isNotBlank()) { append('\n'); append(st) }
                }
                statusView.setTextColor(
                    when {
                        !svcOn -> 0xFFFF8A80.toInt()
                        waiting -> 0xFFFFD24A.toInt()
                        else -> 0xFFE6E5EE.toInt()
                    }
                )
                delay(700)
            }
        }
    }

    private fun log(line: String) {
        handler.post {
            val old = logView.text?.toString().orEmpty()
            val merged = (line + "\n" + old).lines().take(40).joinToString("\n")
            logView.text = merged
            logBox.visibility = View.VISIBLE
        }
    }

    private fun guard(action: String, block: suspend () -> Unit) {
        if (busy) { log("⏳ đang bận, bỏ qua: $action"); return }
        if (!CapCutAccessibilityService.connected()) {
            log("⚠ Chưa bật trợ năng")
            return
        }
        busy = true
        scope.launch {
            try {
                block()
            } catch (t: Throwable) {
                log("✕ $action: ${t.message}")
            } finally {
                busy = false
            }
        }
    }

    // ─────────────────────────── HÀNH ĐỘNG ───────────────────────────

    private fun doContinue() {
        val agent = AppGraph.capcut
        if (agent.isWaiting) {
            agent.continueNow()
            log("▶ Đã nhả cổng — đi tiếp")
        } else {
            agent.stepByStep = true
            log("▶ Đã bật Từng bước (kịch bản sẽ dừng sau mỗi hành động)")
        }
    }

    private fun doCancel() {
        AppGraph.capcut.cancelRun()
        log("■ Đã yêu cầu dừng kịch bản")
    }

    private fun doReadScreen() = guard("Đọc màn hình") {
        val svc = CapCutAccessibilityService.instance
        if (svc == null) { log("⚠ Chưa bật trợ năng"); return@guard }
        val texts = svc.visibleTexts()
        val pkg = svc.activePackage().ifBlank { "?" }
        log("── $pkg · ${texts.size} chữ ──")
        if (texts.isEmpty()) {
            log("(trống) CapCut có thể đang bảo vệ nội dung.")
        } else {
            texts.take(50).forEach { log("· $it") }
        }
    }

    private fun doDump() = guard("Dump giao diện") {
        val dump = AppGraph.capcut.dumpAllWindows()
        val file = java.io.File(getExternalFilesDir(null), "capcut-dump.txt")
        runCatching { file.writeText(dump) }
        log("── DUMP ${dump.length} ký tự ──")
        dump.lines().take(30).forEach { log(it) }
        log("→ lưu: ${file.absolutePath}")
    }

    private fun doTapCenter() = guard("Chạm tâm") {
        val r = AppGraph.capcut.tapFraction(0.5f, 0.5f)
        log("${if (r.ok) "✓" else "✕"} ${r.step}: ${r.detail}")
    }

    private fun doSwipeHorizontal() = guard("Vuốt ngang") {
        val r = AppGraph.capcut.swipeFraction(0.82f, 0.5f, 0.18f, 0.5f, 320L)
        log("${if (r.ok) "✓" else "✕"} ${r.step}: ${r.detail}")
    }

    private fun doScrollToolbar(forward: Boolean) = guard("Cuộn thanh công cụ") {
        val r = AppGraph.capcut.scrollToolbar(forward)
        log("${if (r.ok) "✓" else "✕"} ${r.step}: ${r.detail}")
    }
}
