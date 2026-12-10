package vn.nang.aieditor.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import vn.nang.aieditor.MainActivity

/**
 * DỊCH VỤ GIỮ TIẾN TRÌNH SỐNG.
 *
 * VÌ SAO CẦN:
 * Vòng lặp tự hành chạy trong tiến trình của NANG AI. Khi agent mở CapCut, app NANG
 * bị đẩy xuống nền. Trên máy Xiaomi / OPPO / vivo, hệ thống **giết app nền gần như
 * ngay lập tức** để tiết kiệm pin. Khi đó vòng lặp chết giữa chừng: agent mở được
 * CapCut rồi im luôn, không chạm được gì nữa. Đây là một trong những lý do thật
 * khiến người dùng thấy "nó đéo tương tác được".
 *
 * Dịch vụ này chỉ làm một việc: giữ tiến trình ở mức ưu tiên foreground kèm thông
 * báo, để vòng lặp không bị hệ thống dọn. Bản thân vòng lặp KHÔNG chạy trong đây —
 * nó chạy ở scope cấp ứng dụng (AppGraph.agentScope) để không phụ thuộc Activity.
 */
class AgentService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> startForegroundCompat()
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "AI tự hành trong CapCut",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Giữ cho AI tiếp tục điều khiển CapCut khi app ở nền"
                        setShowBadge(false)
                    }
                )
            }
        }

        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notif = builder
            .setContentTitle("NANG AI đang tự chỉnh sửa trong CapCut")
            .setContentText("Đừng xoá app khỏi danh sách gần đây — AI sẽ dừng.")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setOngoing(true)
            .setContentIntent(open)
            .build()

        runCatching { startForeground(NOTIF_ID, notif) }
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    override fun onDestroy() {
        stopForegroundCompat()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "nang_agent_run"
        private const val NOTIF_ID = 4711
        const val ACTION_START = "vn.nang.aieditor.agent.START"
        const val ACTION_STOP = "vn.nang.aieditor.agent.STOP"

        fun start(context: Context) {
            runCatching {
                val i = Intent(context, AgentService::class.java).setAction(ACTION_START)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, AgentService::class.java).setAction(ACTION_STOP)
                )
            }
        }
    }
}
