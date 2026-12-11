package vn.nang.aieditor.capcut

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale

/**
 * Chuẩn hoá nhãn để so khớp bền vững.
 *
 * CapCut đổi nhãn liên tục giữa các bản: "Phụ đề" / "Phu de" / "PHỤ ĐỀ" / "Captions".
 * Nếu so khớp thô thì mỗi lần CapCut đổi kiểu chữ là agent lại "không thấy nút".
 * Hàm này bỏ dấu tiếng Việt, bỏ ký tự lạ, gộp khoảng trắng ⇒ mọi biến thể về cùng một khoá.
 */
fun capcutNorm(raw: String): String {
    if (raw.isBlank()) return ""
    val nfd = Normalizer.normalize(raw, Normalizer.Form.NFD)
    val noMark = nfd.replace(Regex("\\p{Mn}+"), "")
    return noMark
        .replace('đ', 'd').replace('Đ', 'D')
        .lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9%+ ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

/**
 * MỤC ĐÍCH của một nút — đây chính là "kiến thức về các nút CapCut".
 *
 * Người dùng yêu cầu: *"phải tạo cho nó học các nút, học chỉnh sửa trên CapCut"*.
 * Thay vì bắt agent mò từng chữ, mỗi nút được gán một MỤC ĐÍCH. Khi agent biết
 * mình cần "tự động tạo phụ đề", nó chỉ cần tìm nút có mục đích đó — bất kể CapCut
 * đang hiển thị tiếng Việt, tiếng Anh, có dấu hay không dấu.
 *
 * `keywords` đã được chuẩn hoá sẵn (không dấu, chữ thường) để so trực tiếp.
 */
enum class Purpose(val key: String, val title: String, private val keywords: List<String>) {

    AUTO_CAPTIONS(
        "auto_captions", "Tự động tạo phụ đề", listOf(
            "tu dong tao phu de", "auto captions", "auto caption", "auto subtitle",
            "auto subtitles", "nhan dang giong noi", "speech to text", "tao phu de",
            "generate captions", "phu de tu dong", "nhan dang giong noi tu dong",
            "tao phu de tu dong", "auto generate captions"
        )
    ),

    OPEN_CAPTIONS(
        "open_captions", "Mở bảng phụ đề", listOf(
            "phu de", "captions", "caption", "subtitle", "subtitles", "phu de van ban"
        )
    ),

    LANGUAGE(
        "language", "Chọn ngôn ngữ", listOf(
            "tieng viet", "vietnamese", "ngon ngu", "language", "tieng anh",
            "english", "chon ngon ngu", "select language"
        )
    ),

    GENERATE(
        "generate", "Bắt đầu tạo / nhận dạng", listOf(
            "bat dau", "start", "generate", "nhan dang", "recognize", "tao ngay",
            "bat dau tao", "start generating", "chay", "tao", "create",
            "start now", "bat dau ngay"
        )
    ),

    CONFIRM(
        "confirm", "Xác nhận / Xong", listOf(
            "xong", "done", "hoan tat", "hoan thanh", "finish", "dong", "close",
            "ap dung", "apply", "dong y", "ok", "yes", "chap nhan", "accept"
        )
    ),

    EXPORT(
        "export", "Xuất video", listOf(
            "xuat", "export", "xuat video", "export video", "xuat phim"
        )
    ),

    SAVE(
        "save", "Lưu", listOf(
            "luu", "save", "luu du an", "save project", "luu lai"
        )
    ),

    AUDIO(
        "audio", "Âm thanh / Nhạc", listOf(
            "am thanh", "audio", "nhac", "music", "sound", "them am thanh",
            "add audio", "am thanh goc", "original sound", "nhac nen"
        )
    ),

    TEXT(
        "text", "Văn bản / Chữ", listOf(
            "van ban", "text", "them chu", "add text", "chu", "text tool"
        )
    ),

    TRIM(
        "trim", "Cắt / Chia", listOf(
            "cat", "split", "trim", "chia", "tach", "chia cat", "cat ghep"
        )
    ),

    EFFECTS(
        "effects", "Hiệu ứng / Bộ lọc", listOf(
            "hieu ung", "effects", "effect", "bo loc", "filter", "filters", "loc"
        )
    ),

    TRANSITION(
        "transition", "Chuyển cảnh", listOf(
            "chuyen canh", "transition", "transitions", "hieu ung chuyen canh"
        )
    ),

    RATIO(
        "ratio", "Tỉ lệ khung hình", listOf(
            "ti le", "ty le", "ratio", "aspect", "aspect ratio", "dinh dang",
            "khung hinh", "ti le khung hinh"
        )
    ),

    SPEED(
        "speed", "Tốc độ", listOf(
            "toc do", "speed", "chinh toc do", "change speed"
        )
    ),

    STICKER(
        "sticker", "Nhãn dán", listOf(
            "sticker", "stickers", "nhan dan"
        )
    ),

    BACK(
        "back", "Quay lại", listOf(
            "quay lai", "back", "tro lai", "huy", "cancel", "thoat"
        )
    ),

    OTHER("other", "Khác", emptyList());

    /** Nhãn gợi ý để bấm khi màn hình chưa có nhãn nào khớp (dùng cho clickVerified). */
    fun hintLabels(): List<String> = when (this) {
        AUTO_CAPTIONS -> listOf(
            "Tự động tạo phụ đề", "Auto captions", "Phụ đề tự động", "Nhận dạng giọng nói",
            "Tạo phụ đề", "Auto subtitle", "Tạo phụ đề tự động"
        )
        OPEN_CAPTIONS -> listOf("Phụ đề", "Captions", "Phụ đề tự động", "Văn bản", "Text")
        LANGUAGE -> listOf("Tiếng Việt", "Vietnamese", "Ngôn ngữ", "Language")
        GENERATE -> listOf("Tạo", "Start", "Bắt đầu", "Generate", "Nhận dạng")
        CONFIRM -> listOf("Xong", "Done", "Hoàn tất", "Hoàn thành", "✓", "Đóng", "Close")
        EXPORT -> listOf("Xuất", "Export", "Xuất video")
        SAVE -> listOf("Lưu", "Save", "Lưu dự án")
        AUDIO -> listOf("Âm thanh", "Audio", "Nhạc", "Music", "Thêm âm thanh")
        TEXT -> listOf("Văn bản", "Text", "Thêm chữ")
        TRIM -> listOf("Cắt", "Split", "Trim", "Chia")
        EFFECTS -> listOf("Hiệu ứng", "Effects", "Bộ lọc", "Filters")
        TRANSITION -> listOf("Chuyển cảnh", "Transition")
        RATIO -> listOf("Tỉ lệ khung hình", "Tỷ lệ", "Aspect ratio", "Định dạng")
        SPEED -> listOf("Tốc độ", "Speed")
        STICKER -> listOf("Sticker", "Nhãn dán")
        BACK -> listOf("Quay lại", "Back")
        OTHER -> emptyList()
    }

    /**
     * Từ khoá ngắn (≤4 ký tự) phải khớp **nguyên từ**, nếu không "cat" sẽ khớp
     * trong "cat ghep" nhưng "ok" lại khớp trong "tokyo"…
     */
    private fun hits(label: String, kw: String): Boolean {
        if (kw.isEmpty()) return false
        if (kw.length <= 4) {
            return Regex("(^| )" + Regex.escape(kw) + "( |$)").containsMatchIn(label)
        }
        return label.contains(kw)
    }

    /** Điểm khớp = độ dài từ khoá dài nhất khớp. 0 = không khớp. */
    fun scoreOf(rawLabel: String): Int {
        val label = capcutNorm(rawLabel)
        if (label.isEmpty()) return 0
        return keywords.filter { hits(label, it) }.maxOfOrNull { it.length } ?: 0
    }

    companion object {
        /**
         * Suy ra mục đích của một nhãn.
         *
         * Chấm điểm theo **từ khoá dài nhất** nên "Tự động tạo phụ đề" ra
         * AUTO_CAPTIONS chứ không bị "tạo" kéo về GENERATE — đây chính là lỗi
         * khiến agent bấm "Tạo" trên màn hình sai.
         */
        fun of(rawLabel: String): Purpose {
            if (rawLabel.isBlank()) return OTHER
            var best = OTHER
            var bestScore = 0
            for (p in entries) {
                if (p == OTHER) continue
                val s = p.scoreOf(rawLabel)
                if (s > bestScore) {
                    bestScore = s
                    best = p
                }
            }
            return best
        }

        fun byKey(key: String): Purpose =
            entries.firstOrNull { it.key == key } ?: OTHER
    }
}

/**
 * Một nút đã học: ở màn hình nào, nhãn gì, toạ độ bao nhiêu (theo tỉ lệ 0..1),
 * mục đích gì, bấm xong dẫn tới màn hình nào, và bấm có ăn không.
 */
data class KnownButton(
    val screenKey: String,
    val elemKey: String,
    val label: String,
    val role: String,
    val fx: Float,
    val fy: Float,
    val purpose: Purpose,
    val nextScreenKey: String? = null,
    val hits: Int = 0,
    val misses: Int = 0,
    val source: String = "learned",
    val updatedAt: Long = 0L
) {
    /** Điểm tin cậy: bấm ăn nhiều lần thì lên, bấm trượt thì xuống. */
    val score: Int get() = hits * 3 - misses

    fun toJson(): JSONObject = JSONObject().apply {
        put("screenKey", screenKey)
        put("elemKey", elemKey)
        put("label", label)
        put("role", role)
        put("fx", fx.toDouble())
        put("fy", fy.toDouble())
        put("purpose", purpose.key)
        put("nextScreenKey", nextScreenKey ?: "")
        put("hits", hits)
        put("misses", misses)
        put("source", source)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): KnownButton = KnownButton(
            screenKey = o.optString("screenKey"),
            elemKey = o.optString("elemKey"),
            label = o.optString("label"),
            role = o.optString("role"),
            fx = o.optDouble("fx", 0.5).toFloat(),
            fy = o.optDouble("fy", 0.5).toFloat(),
            purpose = Purpose.byKey(o.optString("purpose")),
            nextScreenKey = o.optString("nextScreenKey").ifBlank { null },
            hits = o.optInt("hits", 0),
            misses = o.optInt("misses", 0),
            source = o.optString("source", "learned"),
            updatedAt = o.optLong("updatedAt", 0L)
        )
    }
}

/**
 * KHO NÚT CAPCUT — trí nhớ dài hạn về giao diện CapCut.
 *
 * Người dùng bật "Chế độ học", tự tay bấm vài nút trong CapCut, app ghi lại:
 * màn hình nào → nút nào → dẫn tới đâu. Lần sau agent đi đúng đường đó thay vì mò.
 *
 * Ngoài phần học từ người dùng, lớp này còn dùng [Purpose] làm **từ điển dựng sẵn**
 * nên agent biết nút ngay cả khi kho còn trống (máy mới cài).
 */
class CapCutKnowledge(private val file: File?) {

    private val lock = Any()
    private val buttons = LinkedHashMap<String, KnownButton>()

    init {
        load()
    }

    val size: Int get() = synchronized(lock) { buttons.size }

    fun all(): List<KnownButton> = synchronized(lock) { buttons.values.toList() }

    fun forScreen(screenKey: String): List<KnownButton> =
        synchronized(lock) { buttons.values.filter { it.screenKey == screenKey } }
            .sortedByDescending { it.score }

    /**
     * Ghi nhớ một nút. Gọi nhiều lần cho cùng một nút thì cộng dồn `hits`
     * và cập nhật toạ độ mới nhất (CapCut đổi vị trí khi xoay màn hình).
     */
    fun remember(
        screenKey: String,
        label: String,
        role: String,
        fx: Float,
        fy: Float,
        purpose: Purpose = Purpose.of(label),
        nextScreenKey: String? = null,
        source: String = "learned"
    ): KnownButton? {
        if (label.isBlank()) return null
        val elem = elemKeyOf(label, role)
        val key = "$screenKey|$elem"
        synchronized(lock) {
            val old = buttons[key]
            val merged = KnownButton(
                screenKey = screenKey,
                elemKey = elem,
                label = label.take(60),
                role = role,
                fx = fx.coerceIn(0f, 1f),
                fy = fy.coerceIn(0f, 1f),
                purpose = if (purpose == Purpose.OTHER && old != null) old.purpose else purpose,
                nextScreenKey = nextScreenKey ?: old?.nextScreenKey,
                hits = (old?.hits ?: 0) + 1,
                misses = old?.misses ?: 0,
                source = if (old?.source == "user") "user" else source,
                updatedAt = System.currentTimeMillis()
            )
            buttons[key] = merged
            trim()
            saveLocked()
            return merged
        }
    }

    /** Ghi nhận nút này dẫn tới màn hình nào (dùng sau khi học xong một cú bấm). */
    fun linkNext(screenKey: String, label: String, nextScreenKey: String) {
        val n = capcutNorm(label)
        if (n.isEmpty()) return
        synchronized(lock) {
            val key = buttons.entries.firstOrNull {
                it.value.screenKey == screenKey && capcutNorm(it.value.label) == n
            }?.key ?: return
            val old = buttons[key] ?: return
            buttons[key] = old.copy(nextScreenKey = nextScreenKey, updatedAt = System.currentTimeMillis())
            saveLocked()
        }
    }

    /** Bấm ăn / trượt — dùng để xếp hạng nút nào nên thử trước. */
    fun recordOutcome(screenKey: String, label: String, worked: Boolean) {
        val n = capcutNorm(label)
        if (n.isEmpty()) return
        synchronized(lock) {
            val key = buttons.entries.firstOrNull {
                it.value.screenKey == screenKey && capcutNorm(it.value.label) == n
            }?.key ?: return
            val old = buttons[key] ?: return
            buttons[key] = old.copy(
                hits = if (worked) old.hits + 1 else old.hits,
                misses = if (worked) old.misses else old.misses + 1,
                updatedAt = System.currentTimeMillis()
            )
            saveLocked()
        }
    }

    /**
     * API QUAN TRỌNG NHẤT: với một mục đích, trả về **các nhãn đang thật sự hiện
     * trên màn hình** cần bấm, xếp theo độ tin cậy.
     *
     * Thứ tự ưu tiên:
     *  1. Nút đã học (người dùng dạy) đúng mục đích và đang hiện → tin nhất.
     *  2. Nhãn đang hiện mà từ điển [Purpose] nhận ra đúng mục đích.
     *  3. Nút đã học có nhãn gần giống (một bên chứa bên kia).
     */
    fun labelsFor(purpose: Purpose, visible: List<String>): List<String> {
        if (purpose == Purpose.OTHER) return emptyList()
        val normVisible = visible
            .map { it.trim() to capcutNorm(it) }
            .filter { it.second.isNotBlank() }
        if (normVisible.isEmpty()) return emptyList()

        val learned = synchronized(lock) { buttons.values.toList() }
        val out = ArrayList<String>()

        // 1) đã học + đúng mục đích + đang hiện
        val learnedHits = normVisible.mapNotNull { (raw, n) ->
            val b = learned.filter { it.purpose == purpose && capcutNorm(it.label) == n }
                .maxByOrNull { it.score }
            if (b != null) raw to b.score else null
        }.sortedByDescending { it.second }
        learnedHits.forEach { if (out.none { o -> o == it.first }) out.add(it.first) }

        // 2) từ điển dựng sẵn
        normVisible.forEach { (raw, _) ->
            if (out.none { it == raw } && Purpose.of(raw) == purpose) out.add(raw)
        }

        // 3) đã học nhưng nhãn lệch nhẹ
        normVisible.forEach { (raw, n) ->
            if (out.none { it == raw }) {
                val b = learned.filter { it.purpose == purpose }
                    .firstOrNull { b ->
                        val bn = capcutNorm(b.label)
                        bn.isNotEmpty() && (bn.contains(n) || n.contains(bn)) && minOf(bn.length, n.length) >= 4
                    }
                if (b != null) out.add(raw)
            }
        }
        return out.distinct()
    }

    /** Các mục đích đang có mặt trên màn hình — để agent biết "ở đây làm được gì". */
    fun purposesOn(visible: List<String>): List<Purpose> =
        visible.map { Purpose.of(it) }.filter { it != Purpose.OTHER }.distinct()

    fun summary(limit: Int = 12): String {
        val all = all()
        if (all.isEmpty()) {
            return "Kho nút đang trống. Bật \"Chế độ học\", mở CapCut rồi tự tay bấm các nút bạn muốn " +
                "NANG làm (Phụ đề → Tự động tạo phụ đề → Tạo → Xong). Mỗi lần bấm sẽ được ghi lại."
        }
        val sb = StringBuilder("Đã học ${all.size} nút:\n")
        all.sortedByDescending { it.score }.take(limit).forEach { b ->
            sb.append("• \"").append(b.label).append("\" → ").append(b.purpose.title)
            sb.append(" (bấm ăn ").append(b.hits).append(", trượt ").append(b.misses).append(")\n")
        }
        if (all.size > limit) sb.append("… và ").append(all.size - limit).append(" nút nữa")
        return sb.toString().trimEnd()
    }

    fun clear() {
        synchronized(lock) {
            buttons.clear()
            saveLocked()
        }
    }

    fun exportJson(): String = synchronized(lock) {
        val arr = JSONArray()
        buttons.values.forEach { arr.put(it.toJson()) }
        JSONObject().put("version", 1).put("buttons", arr).toString(2)
    }

    /** Nhập kho từ JSON (dùng để chia sẻ kho nút giữa các máy). Trả về số nút nhập được. */
    fun importJson(raw: String): Int {
        val arr = runCatching {
            val t = raw.trim()
            val start = t.indexOf('{').let { if (it < 0) 0 else it }
            JSONObject(t.substring(start)).optJSONArray("buttons") ?: JSONArray(t.substring(start))
        }.getOrNull() ?: return 0
        var n = 0
        synchronized(lock) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val b = KnownButton.fromJson(o)
                if (b.label.isBlank() || b.screenKey.isBlank()) continue
                buttons["${b.screenKey}|${b.elemKey}"] = b
                n++
            }
            trim()
            saveLocked()
        }
        return n
    }

    private fun trim() {
        while (buttons.size > MAX_BUTTONS) {
            val worst = buttons.entries.minByOrNull { it.value.score }?.key ?: break
            buttons.remove(worst)
        }
    }

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        runCatching {
            val root = JSONObject(f.readText())
            val arr = root.optJSONArray("buttons") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val b = KnownButton.fromJson(o)
                if (b.label.isNotBlank() && b.screenKey.isNotBlank()) {
                    buttons["${b.screenKey}|${b.elemKey}"] = b
                }
            }
        }
    }

    private fun saveLocked() {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val arr = JSONArray()
            buttons.values.forEach { arr.put(it.toJson()) }
            f.writeText(JSONObject().put("version", 1).put("buttons", arr).toString())
        }
    }

    companion object {
        private const val MAX_BUTTONS = 600

        @Volatile
        private var cached: CapCutKnowledge? = null

        fun get(context: Context): CapCutKnowledge {
            cached?.let { return it }
            return synchronized(this) {
                cached ?: CapCutKnowledge(File(context.filesDir, "capcut_knowledge.json"))
                    .also { cached = it }
            }
        }

        /** Dùng cho unit test: `file = null` ⇒ chỉ nằm trong RAM. */
        fun forTest(file: File? = null): CapCutKnowledge = CapCutKnowledge(file)

        /**
         * Dấu vân tay màn hình: tập nhãn đã sắp xếp, **bỏ toạ độ**.
         * CapCut vẽ lại view liên tục nên toạ độ đổi vài pixel dù nội dung không đổi.
         */
        fun screenKeyOf(labels: Collection<String>): String {
            val parts = labels.map { capcutNorm(it) }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
                .take(60)
            if (parts.isEmpty()) return "empty"
            var h = 1125899906842597L
            for (p in parts) h = 31 * h + p.hashCode()
            return "s" + java.lang.Long.toHexString(h) + "_" + parts.size
        }

        fun elemKeyOf(label: String, role: String): String =
            capcutNorm(label) + "|" + capcutNorm(role)
    }
}
