package vn.nang.aieditor.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File
import java.io.FileOutputStream

/**
 * Quan sát màn hình bằng MediaProjection (người dùng cấp quyền từng phiên).
 *
 * THỨ TỰ BẮT BUỘC — sai là service tự dừng ngay:
 *   1. startForeground(type = mediaProjection)   <-- PHẢI TRƯỚC
 *   2. getMediaProjection(resultCode, data)
 *   3. projection.registerCallback(...)
 *   4. projection.createVirtualDisplay(...)
 *
 * Nếu gọi getMediaProjection() khi chưa có foreground service kiểu mediaProjection
 * đang chạy, Android ném:
 *   SecurityException: Media projections require a foreground service of type
 *   ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
 * Ngoài ra startForegroundService() -> onStartCommand() không đồng bộ, nên lần
 * getMediaProjection đầu tiên có thể vẫn chạy quá sớm. Vì vậy phải thử lại vài lần.
 */
class ScreenCaptureService : Service() {

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var width = 1080
    private var height = 1920
    private var density = 420
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        lastError = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
                if (data == null) {
                    fail("Không nhận được token chia sẻ màn hình từ hệ thống.")
                    return START_NOT_STICKY
                }
                // (1) Lên foreground TRƯỚC — điều kiện tiên quyết của getMediaProjection().
                if (!startForegroundCompat()) {
                    fail(lastError ?: "Không lên được foreground service.")
                    return START_NOT_STICKY
                }
                // (2) Lấy token, có thử lại vì FGS chưa đăng ký kịp.
                acquireProjection(resultCode, data, attempt = 0)
            }
            ACTION_STOP -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun acquireProjection(resultCode: Int, data: Intent, attempt: Int) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val proj = try {
            manager.getMediaProjection(resultCode, data)
        } catch (e: SecurityException) {
            // FGS chưa kịp đăng ký -> thử lại sau 250ms, tối đa 8 lần (~2s).
            if (attempt < MAX_ATTEMPTS) {
                lastError = "Đang chờ foreground service đăng ký (lần ${attempt + 1}/$MAX_ATTEMPTS)..."
                handler.postDelayed({ acquireProjection(resultCode, data, attempt + 1) }, 250)
            } else {
                fail(
                    "getMediaProjection bị từ chối sau $MAX_ATTEMPTS lần thử. " +
                        "Hệ thống không chấp nhận foreground service kiểu mediaProjection. " +
                        "Chi tiết: ${e.message}"
                )
            }
            return
        } catch (e: Exception) {
            fail("getMediaProjection lỗi: ${e.javaClass.simpleName}: ${e.message}")
            return
        }

        if (proj == null) {
            fail("Hệ thống trả về null cho MediaProjection (resultCode=$resultCode). Thường là chưa bấm Cho phép.")
            return
        }
        projection = proj

        // (3) Callback PHẢI đăng ký trước createVirtualDisplay, nếu không sẽ IllegalStateException.
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                lastError = "Hệ thống đã dừng chia sẻ màn hình (người dùng bấm Dừng, khóa máy, hoặc phiên khác mở)."
                release()
                stopSelf()
            }
        }, handler)

        val metrics = resources.displayMetrics
        width = metrics.widthPixels.coerceAtLeast(1)
        height = metrics.heightPixels.coerceAtLeast(1)
        density = metrics.densityDpi

        val newReader = try {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        } catch (e: Exception) {
            fail("ImageReader lỗi: ${e.message}")
            return
        }
        reader = newReader

        // (4) VirtualDisplay
        display = try {
            proj.createVirtualDisplay(
                "nang-observer",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface, null, handler
            )
        } catch (e: Exception) {
            fail("createVirtualDisplay lỗi: ${e.javaClass.simpleName}: ${e.message}")
            return
        }
        if (display == null) {
            fail("Không tạo được VirtualDisplay.")
            return
        }
        lastError = null
    }

    private fun fail(reason: String) {
        lastError = reason
        release()
        stopSelf()
    }

    private fun startForegroundCompat(): Boolean {
        return try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Quan sát màn hình", NotificationManager.IMPORTANCE_LOW)
                )
            }
            val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("NANG AI đang quan sát màn hình")
                .setContentText("AI đọc giao diện để hướng dẫn thao tác CapCut")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build()
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else 0
            )
            true
        } catch (e: Exception) {
            lastError = "startForeground lỗi: ${e.javaClass.simpleName}: ${e.message}"
            false
        }
    }

    /** Chụp một frame; poll vì VirtualDisplay cần vài trăm ms mới có frame đầu. */
    fun capture(timeoutMs: Long = 4000): File? {
        val r = reader ?: run {
            lastError = lastError ?: "Chưa có ImageReader (chưa cấp quyền hoặc service đã dừng)."
            return null
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        var image: Image? = null
        while (System.currentTimeMillis() < deadline) {
            image = runCatching { r.acquireLatestImage() }.getOrNull()
            if (image != null) break
            try {
                Thread.sleep(120)
            } catch (e: InterruptedException) {
                return null
            }
        }
        val img = image ?: run {
            lastError = "Không có frame nào trong ${timeoutMs}ms — màn hình có thể đang tắt/khóa."
            return null
        }
        return try {
            val bitmap = img.toBitmap()
            val file = File(cacheDir, "screen_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out) }
            bitmap.recycle()
            file
        } catch (e: Exception) {
            lastError = "Ghi ảnh lỗi: ${e.message}"
            null
        } finally {
            img.close()
        }
    }

    fun isReady(): Boolean = reader != null && display != null

    private fun Image.toBitmap(): Bitmap {
        val plane = planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val w = this.width
        val h = this.height
        val rowPadding = rowStride - pixelStride * w
        val padded = Bitmap.createBitmap(
            w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888
        )
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, w, h)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun release() {
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        release()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "nang_screen"
        private const val NOTIFICATION_ID = 4711
        private const val MAX_ATTEMPTS = 8
        const val ACTION_START = "vn.nang.aieditor.SCREEN_START"
        const val ACTION_STOP = "vn.nang.aieditor.SCREEN_STOP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"

        @Volatile
        var instance: ScreenCaptureService? = null
            private set

        /** Lý do cụ thể của lần thất bại gần nhất — hiển thị thẳng trong app. */
        @Volatile
        var lastError: String? = null
            private set

        fun start(context: Context, resultCode: Int, data: Intent) {
            lastError = null
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                lastError = "Không khởi động được service: ${e.javaClass.simpleName}: ${e.message}"
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, ScreenCaptureService::class.java))
            }
        }
    }
}
