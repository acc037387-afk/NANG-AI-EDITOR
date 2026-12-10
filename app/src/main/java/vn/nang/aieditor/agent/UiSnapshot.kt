package vn.nang.aieditor.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import vn.nang.aieditor.capcut.CapCutAccessibilityService

/**
 * Một phần tử nhìn thấy được trên màn hình, đã đánh số hiệu.
 *
 * Số hiệu là thứ duy nhất AI được phép tham chiếu — nhờ vậy AI không phải "đoán nhãn",
 * nó chỉ nói "bấm #17" và ta bấm đúng node #17 trong ảnh chụp cây giao diện vừa đọc.
 */
data class UiElement(
    val id: Int,
    val label: String,
    val role: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val scrollable: Boolean,
    val editable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val enabled: Boolean,
    val windowIndex: Int,
    val node: AccessibilityNodeInfo?
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val hasArea: Boolean get() = width > 0 && height > 0

    /** Dòng mô tả ngắn gọn cho prompt. */
    fun render(): String {
        val sb = StringBuilder()
        sb.append('#').append(id).append(' ').append(role)
        if (label.isNotBlank()) sb.append(" \"").append(label.replace('\n', ' ')).append('"')
        sb.append(" @").append(cx).append(',').append(cy)
        if (width > 0 && height > 0) sb.append(' ').append(width).append('x').append(height)
        val flags = StringBuilder()
        if (clickable) flags.append(" bấm")
        if (scrollable) flags.append(" cuộn")
        if (editable) flags.append(" nhập")
        if (checkable) flags.append(if (checked) " đã-chọn" else " chưa-chọn")
        if (!enabled) flags.append(" TẮT")
        if (flags.isNotEmpty()) sb.append(" [").append(flags.toString().trim()).append(']')
        return sb.toString()
    }
}

/**
 * Ảnh chụp toàn bộ giao diện tại một thời điểm.
 *
 * Khác với `dumpTree()` (chỉ để người đọc), lớp này tối ưu cho **máy quyết định**:
 *  - gom **mọi** cửa sổ (activity, dialog, popup, bottom sheet, bàn phím…)
 *  - khử trùng lặp (CapCut hay bọc 4–5 lớp view cùng toạ độ, cùng nhãn)
 *  - chỉ giữ node có ý nghĩa (có nhãn / bấm được / cuộn được / nhập được)
 *  - đánh số hiệu tăng dần, ổn định trong cùng một ảnh chụp
 *  - tính `signature` để biết màn hình có thay đổi sau một hành động hay không
 */
class UiSnapshot(
    val packageName: String,
    val elements: List<UiElement>,
    val screenWidth: Int,
    val screenHeight: Int,
    val windowCount: Int,
    val focusedInput: String?
) {

    fun byId(id: Int): UiElement? = elements.firstOrNull { it.id == id }

    /** Các phần tử bấm được — dùng khi AI trả về id không hợp lệ và ta cần tự cứu. */
    fun clickables(): List<UiElement> = elements.filter { it.clickable && it.hasArea }

    fun scrollables(): List<UiElement> = elements.filter { it.scrollable && it.hasArea }

    /**
     * Chữ ký màn hình. Cố tình **bỏ toạ độ** và chỉ giữ nhãn + vai trò + cờ:
     * CapCut vẽ lại view liên tục nên toạ độ đổi vài pixel dù nội dung không đổi,
     * nếu tính cả toạ độ thì mọi hành động đều bị coi là "có tác dụng".
     */
    val signature: String by lazy {
        buildString {
            append(packageName).append('|').append(windowCount).append('|')
            elements.forEach { e ->
                append(e.role).append(':').append(e.label).append(':')
                    .append(if (e.clickable) 1 else 0)
                    .append(if (e.checked) 1 else 0)
                    .append(';')
            }
        }
    }

    /** Tập nhãn — dùng để phát hiện "màn hình đã sang trang khác" theo ngữ nghĩa. */
    val labels: Set<String> by lazy {
        elements.mapNotNull { it.label.takeIf { l -> l.isNotBlank() } }.toSet()
    }

    fun toPrompt(maxChars: Int = 6000): String {
        val sb = StringBuilder()
        sb.append("MÀN HÌNH HIỆN TẠI\n")
        sb.append("package=").append(packageName.ifBlank { "?" })
            .append("  kích thước=").append(screenWidth).append('x').append(screenHeight)
            .append("  số cửa sổ=").append(windowCount).append('\n')
        if (focusedInput != null) sb.append("ô nhập đang focus: ").append(focusedInput).append('\n')
        if (elements.isEmpty()) {
            sb.append("(không đọc được phần tử nào — màn hình có thể là canvas vẽ tay ")
                .append("hoặc ứng dụng đang chuyển trang; hãy dùng tap_xy theo ảnh)\n")
            return sb.toString()
        }
        sb.append("PHẦN TỬ (số hiệu để tham chiếu)\n")
        for (e in elements) {
            val line = e.render()
            if (sb.length + line.length > maxChars) {
                sb.append("… còn ").append(elements.size - e.id + 1).append(" phần tử nữa\n")
                break
            }
            sb.append(line).append('\n')
        }
        return sb.toString()
    }
}

/**
 * Đọc màn hình. Không giữ trạng thái — mỗi lượt agent gọi lại để có ảnh chụp mới.
 */
object ScreenReader {

    private val ROLE_MAP = mapOf(
        "android.widget.Button" to "nút",
        "android.widget.ImageButton" to "nút-ảnh",
        "android.widget.TextView" to "chữ",
        "android.widget.EditText" to "ô-nhập",
        "android.widget.ImageView" to "ảnh",
        "android.widget.CheckBox" to "hộp-chọn",
        "android.widget.Switch" to "công-tắc",
        "android.widget.Spinner" to "chọn",
        "android.widget.SeekBar" to "thanh-trượt",
        "androidx.recyclerview.widget.RecyclerView" to "danh-sách",
        "androidx.viewpager.widget.ViewPager" to "trang",
        "android.webkit.WebView" to "web",
        "android.widget.FrameLayout" to "khung",
        "android.widget.LinearLayout" to "khung",
        "android.widget.RelativeLayout" to "khung",
        "android.widget.ScrollView" to "vùng-cuộn",
        "android.widget.HorizontalScrollView" to "vùng-cuộn-ngang"
    )

    fun capture(service: CapCutAccessibilityService, maxElements: Int = 120): UiSnapshot {
        val roots = runCatching { service.allRoots() }.getOrDefault(emptyList())
        val (sw, sh) = runCatching { service.screenSize() }.getOrDefault(1080 to 2400)
        val pkg = runCatching { service.activePackage() }.getOrDefault("")

        val out = ArrayList<UiElement>(maxElements)
        val seen = HashSet<String>()
        var id = 0
        var guard = 0
        var focused: String? = null

        roots.forEachIndexed { windowIndex, root ->
            val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            stack.add(root to 0)
            while (stack.isNotEmpty() && guard++ < 12_000 && out.size < maxElements) {
                val (node, depth) = stack.removeLast()
                if (depth > 30) continue

                val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
                val rect = Rect()
                runCatching { node.getBoundsInScreen(rect) }
                val hasArea = rect.width() > 0 && rect.height() > 0
                val inScreen = rect.left < sw && rect.right > 0 && rect.top < sh && rect.bottom > 0

                val rawText = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val label = rawText.ifBlank { desc }.replace(Regex("\\s+"), " ").take(80)

                val editable = runCatching { node.isEditable }.getOrDefault(false)
                val scrollable = runCatching { node.isScrollable }.getOrDefault(false)
                val checkable = runCatching { node.isCheckable }.getOrDefault(false)
                val checked = runCatching { node.isChecked }.getOrDefault(false)
                val enabled = runCatching { node.isEnabled }.getOrDefault(true)
                val selfClickable = runCatching { node.isClickable }.getOrDefault(false)

                if (editable && focused == null && runCatching { node.isFocused }.getOrDefault(false)) {
                    focused = label.ifBlank { "(ô nhập không nhãn)" }
                }

                val interesting = label.isNotBlank() || selfClickable || scrollable || editable
                if (visible && hasArea && inScreen && interesting) {
                    val clickable = selfClickable || hasClickableAncestor(node, 6)
                    val key = "$label|${rect.left},${rect.top},${rect.right},${rect.bottom}|$clickable"
                    if (seen.add(key)) {
                        out.add(
                            UiElement(
                                id = id++,
                                label = label,
                                role = roleOf(node),
                                left = rect.left,
                                top = rect.top,
                                right = rect.right,
                                bottom = rect.bottom,
                                clickable = clickable,
                                scrollable = scrollable,
                                editable = editable,
                                checkable = checkable,
                                checked = checked,
                                enabled = enabled,
                                windowIndex = windowIndex,
                                node = node
                            )
                        )
                    }
                }

                for (i in 0 until runCatching { node.childCount }.getOrDefault(0)) {
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    stack.add(child to depth + 1)
                }
            }
        }

        return UiSnapshot(
            packageName = pkg,
            elements = out,
            screenWidth = sw,
            screenHeight = sh,
            windowCount = roots.size,
            focusedInput = focused
        )
    }

    private fun roleOf(node: AccessibilityNodeInfo): String {
        val cls = runCatching { node.className?.toString() }.getOrNull().orEmpty()
        ROLE_MAP[cls]?.let { return it }
        val short = cls.substringAfterLast('.')
        return when {
            short.contains("Button", true) -> "nút"
            short.contains("Text", true) -> "chữ"
            short.contains("Image", true) -> "ảnh"
            short.contains("Edit", true) -> "ô-nhập"
            short.contains("Recycler", true) || short.contains("List", true) -> "danh-sách"
            short.isBlank() -> "?"
            else -> short.lowercase()
        }
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo, maxDepth: Int): Boolean {
        var cur = node
        var d = 0
        while (d < maxDepth) {
            val parent = runCatching { cur.parent }.getOrNull() ?: return false
            if (runCatching { parent.isClickable }.getOrDefault(false)) return true
            cur = parent
            d++
        }
        return false
    }
}
