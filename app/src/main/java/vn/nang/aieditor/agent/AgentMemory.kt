package vn.nang.aieditor.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Trí nhớ dài hạn của agent.
 *
 * Hai thứ được giữ lại giữa các lần chạy:
 *  - `notes`: bài học do chính AI viết ra ("thanh công cụ CapCut phải vuốt ngang",
 *    "nút Xuất nằm góc trên phải, phải bấm 2 lần mới ăn"). Lần sau AI đọc lại và
 *    không phải mò lại từ đầu — đây là phần "tự học" thật sự.
 *  - `deadEnds`: cặp (màn hình, hành động) đã chứng minh **không có tác dụng**,
 *    để AI không lặp lại y nguyên.
 */
class AgentMemory(private val file: File) {

    private val notes = ArrayList<String>()
    private val deadEnds = LinkedHashMap<String, String>()

    init { load() }

    fun notesSnapshot(): List<String> = notes.toList()

    fun addNote(note: String): Boolean {
        val clean = note.replace(Regex("\\s+"), " ").trim().take(200)
        if (clean.length < 4) return false
        if (notes.any { it.equals(clean, ignoreCase = true) }) return false
        notes.add(clean)
        while (notes.size > MAX_NOTES) notes.removeAt(0)
        save()
        return true
    }

    fun markDeadEnd(key: String, why: String) {
        deadEnds[key] = why.take(120)
        while (deadEnds.size > MAX_DEAD_ENDS) {
            val first = deadEnds.keys.firstOrNull() ?: break
            deadEnds.remove(first)
        }
        save()
    }

    fun isDeadEnd(key: String): Boolean = deadEnds.containsKey(key)

    fun forget() {
        notes.clear()
        deadEnds.clear()
        save()
    }

    fun summaryForPrompt(limit: Int = 12): String {
        if (notes.isEmpty()) return ""
        return notes.takeLast(limit).joinToString("\n") { "• $it" }
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val root = JSONObject(file.readText())
            root.optJSONArray("notes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) notes.add(s)
                }
            }
            root.optJSONObject("deadEnds")?.let { obj ->
                obj.keys().forEach { k -> deadEnds[k] = obj.optString(k) }
            }
        }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject()
            root.put("notes", JSONArray(notes))
            val de = JSONObject()
            deadEnds.forEach { (k, v) -> de.put(k, v) }
            root.put("deadEnds", de)
            file.writeText(root.toString())
        }
    }

    companion object {
        private const val MAX_NOTES = 40
        private const val MAX_DEAD_ENDS = 80

        fun load(context: Context): AgentMemory =
            AgentMemory(File(context.filesDir, "agent_memory.json"))
    }
}
