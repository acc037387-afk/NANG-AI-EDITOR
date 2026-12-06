package vn.nang.aieditor.capcut

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.io.FileOutputStream

/**
 * Dịch vụ trợ năng đọc cây giao diện CapCut và thực hiện thao tác thay người dùng.
 * Chỉ hoạt động khi người dùng bật trong Cài đặt → Trợ năng.
 */
class CapCutAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        // Lớp bảo vệ thứ hai: chỉ ghi nhận sự kiện từ CapCut hoặc chính app này.
        // Nhờ vậy app không bao giờ đọc nội dung của ngân hàng, ví điện tử, tin nhắn...
        if (pkg in ALLOWED_PACKAGES) lastPackage = pkg
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun root(): AccessibilityNodeInfo? = runCatching { rootInActiveWindow }.getOrNull()

    fun visibleTexts(): List<String> {
        val out = LinkedHashSet<String>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 30) return
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root(), 0)
        return out.toList()
    }

    fun find(
        text: String? = null,
        viewId: String? = null,
        description: String? = null,
        exact: Boolean = false
    ): AccessibilityNodeInfo? {
        val root = root() ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 4000) {
            val node = queue.removeFirst()
            val nodeText = node.text?.toString()?.trim().orEmpty()
            val nodeDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val idMatch = viewId != null && node.viewIdResourceName?.endsWith(viewId) == true
            val textMatch = text != null && (
                if (exact) nodeText.equals(text, ignoreCase = true)
                else nodeText.contains(text, ignoreCase = true)
                )
            val descMatch = description != null && (
                if (exact) nodeDesc.equals(description, ignoreCase = true)
                else nodeDesc.contains(description, ignoreCase = true)
                )
            if (idMatch || textMatch || descMatch) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    fun click(text: String, exact: Boolean = false): Boolean {
        val node = find(text = text, exact = exact) ?: return false
        return clickNode(node)
    }

    fun clickAny(vararg texts: String): String? {
        for (t in texts) {
            val node = find(text = t) ?: continue
            if (clickNode(node)) return t
        }
        return null
    }

    fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
            depth++
        }
        return runCatching {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() <= 0 || bounds.height() <= 0) return false
            val path = android.graphics.Path()
            path.moveTo(bounds.centerX().toFloat(), bounds.centerY().toFloat())
            val gesture = dispatchGesture(
                GestureDescription.Builder().addStroke(
                    GestureDescription.StrokeDescription(path, 0, 60)
                ).build(), null, null
            )
            gesture
        }.getOrDefault(false)
    }

    fun setTextInFocused(value: String): Boolean {
        val root = root() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = android.os.Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    /** Chụp màn hình qua API trợ năng (Android 11+) để AI quan sát. */
    fun screenshot(target: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        var ok = false
        val latch = java.util.concurrent.CountDownLatch(1)
        takeScreenshot(
            android.view.Display.DEFAULT_DISPLAY,
            java.util.concurrent.Executors.newSingleThreadExecutor(),
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    runCatching {
                        val bitmap = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val copy = bitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        FileOutputStream(target).use { out ->
                            copy?.compress(Bitmap.CompressFormat.JPEG, 80, out)
                        }
                        result.hardwareBuffer.close()
                        ok = copy != null
                    }
                    latch.countDown()
                }

                override fun onFailure(errorCode: Int) {
                    latch.countDown()
                }
            }
        )
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return ok
    }

    companion object {
        val ALLOWED_PACKAGES = setOf(
            "com.lemon.lvoverseas",
            "com.lemon.lv",
            "com.lemon.lvoverseas.intl",
            "com.lemon.capcut",
            "vn.nang.aieditor"
        )

        @Volatile
        var instance: CapCutAccessibilityService? = null
            private set
        @Volatile
        var lastPackage: String = ""

        fun connected(): Boolean = instance != null
    }
}
