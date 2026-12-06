package vn.nang.aieditor.editor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Giữ tiến trình render sống khi người dùng chuyển app, kèm tiến độ trên notification.
 */
class RenderService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Dựng video", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startWith("Đang chuẩn bị dựng video", 0)
        return START_NOT_STICKY
    }

    private fun startWith(text: String, progress: Int) {
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("NANG AI đang dựng video")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setProgress(100, progress, progress <= 0)
            .build()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
    }

    fun update(text: String, fraction: Float) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("NANG AI đang dựng video")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .setProgress(100, (fraction * 100).toInt(), false)
                .build()
        )
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "nang_render"
        private const val NOTIFICATION_ID = 4712
        const val ACTION_STOP = "vn.nang.aieditor.RENDER_STOP"

        @Volatile
        var instance: RenderService? = null
            private set

        fun start(context: Context) {
            val intent = Intent(context, RenderService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            // startService() từ background sẽ ném IllegalStateException trên Android 8+,
            // nên dừng thẳng service thay vì gửi ACTION_STOP.
            runCatching { context.stopService(Intent(context, RenderService::class.java)) }
        }
    }
}
