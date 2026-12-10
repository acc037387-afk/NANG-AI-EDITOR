package vn.nang.aieditor.agent

import org.json.JSONObject

/**
 * Một quyết định của AI cho đúng MỘT bước.
 *
 * Toàn bộ giao thức nằm ở đây để agent và prompt không bao giờ lệch nhau.
 */
data class AgentDecision(
    val thought: String,
    val action: String,
    val id: Int? = null,
    val x: Int? = null,
    val y: Int? = null,
    val x1: Int? = null,
    val y1: Int? = null,
    val x2: Int? = null,
    val y2: Int? = null,
    val durationMs: Int? = null,
    val text: String? = null,
    val direction: String? = null,
    val waitMs: Int? = null,
    val pkg: String? = null,
    val summary: String? = null,
    val reason: String? = null,
    val note: String? = null,
    val raw: String = ""
) {
    val isTerminal: Boolean get() = action == ACT_DONE || action == ACT_FAIL
    val isNote: Boolean get() = action == ACT_NOTE

    /** Mô tả ngắn để ghi nhật ký và để AI đọc lại lịch sử của chính nó. */
    fun describe(): String = when (action) {
        ACT_TAP -> "bấm #$id"
        ACT_TAP_XY -> "chạm ($x,$y)"
        ACT_LONG_PRESS -> "nhấn giữ ($x,$y)"
        ACT_SWIPE -> "vuốt ($x1,$y1)→($x2,$y2)"
        ACT_TYPE -> "nhập \"${text.orEmpty().take(40)}\"" + (id?.let { " vào #$it" } ?: "")
        ACT_SCROLL -> "cuộn ${direction ?: "xuống"}" + (id?.let { " #$it" } ?: "")
        ACT_BACK -> "quay lại"
        ACT_HOME -> "về màn hình chính"
        ACT_WAIT -> "chờ ${waitMs ?: 1000}ms"
        ACT_LAUNCH -> "mở ${pkg ?: "CapCut"}"
        ACT_NOTE -> "ghi nhớ: ${note.orEmpty().take(60)}"
        ACT_DONE -> "XONG: ${summary.orEmpty().take(80)}"
        ACT_FAIL -> "BỎ: ${reason.orEmpty().take(80)}"
        else -> "$action ${raw.take(60)}"
    }

    companion object {
        const val ACT_TAP = "tap"
        const val ACT_TAP_XY = "tap_xy"
        const val ACT_LONG_PRESS = "long_press"
        const val ACT_SWIPE = "swipe"
        const val ACT_TYPE = "type"
        const val ACT_SCROLL = "scroll"
        const val ACT_BACK = "back"
        const val ACT_HOME = "home"
        const val ACT_WAIT = "wait"
        const val ACT_LAUNCH = "launch"
        const val ACT_NOTE = "note"
        const val ACT_DONE = "done"
        const val ACT_FAIL = "fail"

        val ALL = listOf(
            ACT_TAP, ACT_TAP_XY, ACT_LONG_PRESS, ACT_SWIPE, ACT_TYPE,
            ACT_SCROLL, ACT_BACK, ACT_HOME, ACT_WAIT, ACT_LAUNCH,
            ACT_NOTE, ACT_DONE, ACT_FAIL
        )

        /**
         * Model hay trả về: có ```json fence, có lời dẫn trước JSON, hoặc JSON nằm lẫn
         * trong câu. Ta bóc bằng cách tìm khối `{...}` cân bằng đầu tiên.
         */
        fun extractJson(raw: String): String? {
            val cleaned = raw
                .replace("```json", "")
                .replace("```JSON", "")
                .replace("```", "")
                .trim()
            if (cleaned.startsWith("{") && cleaned.endsWith("}")) return cleaned

            var depth = 0
            var start = -1
            var inString = false
            var escape = false
            for ((i, ch) in cleaned.withIndex()) {
                if (inString) {
                    when {
                        escape -> escape = false
                        ch == '\\' -> escape = true
                        ch == '"' -> inString = false
                    }
                    continue
                }
                when (ch) {
                    '"' -> inString = true
                    '{' -> {
                        if (depth == 0) start = i
                        depth++
                    }
                    '}' -> {
                        depth--
                        if (depth == 0 && start >= 0) return cleaned.substring(start, i + 1)
                    }
                }
            }
            return null
        }

        fun parse(raw: String): AgentDecision? {
            val jsonText = extractJson(raw) ?: return null
            val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null

            val action = obj.optString("action").trim().lowercase()
                .ifBlank { obj.optString("type").trim().lowercase() }
            if (action.isBlank()) return null
            if (action !in ALL) {
                // Model đôi khi trả "click"/"press" thay vì "tap".
                val alias = when (action) {
                    "click", "press", "tap_element", "tap_node" -> ACT_TAP
                    "click_xy", "click_at", "tap_at" -> ACT_TAP_XY
                    "longpress", "hold", "long_click" -> ACT_LONG_PRESS
                    "drag", "swipe_gesture" -> ACT_SWIPE
                    "input", "set_text", "enter_text", "fill" -> ACT_TYPE
                    "swipe_up", "swipe_down", "scroll_down", "scroll_up" -> ACT_SCROLL
                    "finish", "complete", "stop" -> ACT_DONE
                    "give_up", "abort", "error" -> ACT_FAIL
                    else -> return null
                }
                return build(alias, obj, raw)
            }
            return build(action, obj, raw)
        }

        private fun build(action: String, obj: JSONObject, raw: String): AgentDecision {
            fun int(vararg keys: String): Int? {
                for (k in keys) {
                    if (!obj.has(k)) continue
                    val v = obj.opt(k)
                    val n = when (v) {
                        is Number -> v.toInt()
                        is String -> v.trim().toFloatOrNull()?.toInt()
                        else -> null
                    }
                    if (n != null) return n
                }
                return null
            }

            fun str(vararg keys: String): String? {
                for (k in keys) {
                    if (!obj.has(k)) continue
                    val v = obj.optString(k).trim()
                    if (v.isNotEmpty() && v != "null") return v
                }
                return null
            }

            return AgentDecision(
                thought = str("thought", "reasoning", "why", "ly_do").orEmpty(),
                action = action,
                id = int("id", "index", "element", "element_id", "target"),
                x = int("x"),
                y = int("y"),
                x1 = int("x1", "from_x", "start_x"),
                y1 = int("y1", "from_y", "start_y"),
                x2 = int("x2", "to_x", "end_x"),
                y2 = int("y2", "to_y", "end_y"),
                durationMs = int("duration", "duration_ms", "ms"),
                text = str("text", "value", "content"),
                direction = str("direction", "dir"),
                waitMs = int("wait_ms", "ms", "duration"),
                pkg = str("package", "pkg", "app"),
                summary = str("summary", "message", "result"),
                reason = str("reason", "error", "why"),
                note = str("note", "text", "memo"),
                raw = raw
            )
        }
    }
}
