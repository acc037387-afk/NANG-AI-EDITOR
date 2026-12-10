package vn.nang.aieditor.agent

import java.text.Normalizer

/**
 * BỘ NÃO CỤC BỘ — không cần API key, không cần mạng, không cần model.
 *
 * VÌ SAO PHẢI CÓ:
 * Bản 1.4.0 để `decide()` trả về `null` khi model trả lời sai định dạng JSON.
 * Vòng lặp khi đó chỉ `continue` — nghĩa là chạy hết 30 bước mà KHÔNG thực hiện
 * một cú chạm nào lên CapCut. Người dùng thấy đúng hiện tượng "nó đéo tương tác
 * được gì cả", dù API key vẫn đúng và vẫn tốn tiền gọi model.
 *
 * Lớp này là lưới an toàn cuối cùng: nó LUÔN trả về một hành động hợp lệ, dựa
 * trên việc so khớp nhãn tiếng Việt/tiếng Anh của CapCut. Nhờ vậy agent không
 * bao giờ "đứng im". Khi model hoạt động tốt thì model vẫn được ưu tiên — lớp
 * này chỉ ra tay khi model im lặng, trả rác, hoặc hết hạn mức.
 *
 * ── SỬA Ở 1.4.3 (từ log thật của người dùng OPPO CPH2577) ───────────────────
 *   LỖI A: `hit()` so khớp NGƯỢC quá lỏng. Nhãn "AI" (2 ký tự) bị coi là khớp
 *   với "khong phai bay gio" chỉ vì chuỗi đó CHỨA "ai" (trong "phAI").
 *   → Sửa: so khớp ngược chỉ khi nhãn dài >= 5 ký tự.
 *
 *   LỖI B: heuristic "ô lớn nhất là thumbnail video" bấm trúng ô địa chỉ API
 *   "https://api.openai.com/v1/chat/completions" trong tab AI của chính app.
 *   → Sửa: loại bỏ mọi phần tử nhập được (editable) và mọi nhãn trông như
 *   URL/API key khỏi mọi danh sách ứng viên.
 *
 *   LỖI C: khi đã vào CapCut mà màn hình chưa có nút bấm được, nó bấm BACK —
 *   tức là tự đá mình ra khỏi CapCut. → Sửa: ở trong CapCut thì KHÔNG BAO GIỜ back.
 *
 * ── SỬA Ở 1.4.4 (từ log thật của bản 1.4.3) ─────────────────────────────────
 *   LỖI D — NẶNG NHẤT: `hit()` dùng `l.contains(k)`, tức là so khớp CHUỖI CON
 *   giữa các TỪ. Log 1.4.3 ghi:
 *       `Có bảng phụ đang chặn ("Bạn, thú cưng và nhiều nhân vật khác đóng vai
 *        chính trong video") — đóng nó để đi tiếp.`
 *   Đó chỉ là một BANNER GIỚI THIỆU của CapCut, không phải bảng chặn. Nó bị coi
 *   là nút đóng chỉ vì câu đó chứa từ "đóng" (trong "đóng vai chính"), mà
 *   G_DISMISS lại có "dong". Agent bấm vào banner → không có gì xảy ra → người
 *   dùng thấy "nó chỉ vào app được, không nhập được dự án".
 *   → Sửa: so khớp theo TỪ (token), không theo chuỗi con. Thêm nữa, ứng viên
 *   "đóng bảng" phải là nhãn NGẮN (<= 4 từ, <= 30 ký tự) — nút đóng thật luôn ngắn,
 *   còn câu quảng cáo thì dài.
 *
 *   LỖI E: chỉ tìm trong các phần tử `clickable`. Trong CapCut, chữ "Tạo dự án mới"
 *   thường KHÔNG mang cờ clickable (cờ đó nằm ở View cha). Vì vậy agent không bao
 *   giờ thấy nút quan trọng nhất của CapCut. → Sửa: tìm trong TẤT CẢ phần tử, ưu
 *   tiên phần tử clickable; nếu không có thì vẫn chạm theo toạ độ tâm của nó
 *   (`ACT_TAP` đã tự fallback sang `tapAt(cx, cy)`).
 *
 *   LỖI F: không có khái niệm "đang ở màn hình nào của CapCut". → Sửa: thêm
 *   `screenKind()` để nhận diện màn hình và ghi vào dòng suy nghĩ, giúp lần sau
 *   đọc log là biết ngay nó kẹt ở đâu.
 */
object LocalBrain {

    // ── Chuẩn hoá tiếng Việt: bỏ dấu, đ→d, lowercase ──────────────────────────
    fun norm(s: String): String {
        if (s.isBlank()) return ""
        val n = Normalizer.normalize(s, Normalizer.Form.NFD)
        val sb = StringBuilder(n.length)
        for (c in n) {
            when {
                c.code in 0x0300..0x036F -> Unit          // dấu thanh rời
                c == 'đ' || c == 'Đ' -> sb.append('d')
                else -> sb.append(c)
            }
        }
        return sb.toString().lowercase().trim()
    }

    /** Tách thành các TỪ. Đây là nền của mọi phép so khớp ở dưới. */
    private fun words(s: String): List<String> =
        norm(s).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    // ── Nhóm nhãn ────────────────────────────────────────────────────────────
    // Chỉ dùng để NHẬN DIỆN, không phải để đi theo thứ tự.
    private val G_DISMISS = listOf(
        "de sau", "later", "bo qua", "skip", "not now", "khong phai bay gio",
        "dong", "close", "tam an", "hieu roi", "got it", "khong cam on", "no thanks",
        "khong cho phep", "deny", "huy", "cancel", "de sau nhe"
    )
    private val G_NEW_PROJECT = listOf(
        "du an moi", "new project", "tao du an", "create project", "create new",
        "bat dau tao", "start creating", "new video", "video moi", "tao video",
        "create video", "du an trong", "blank project", "bat dau", "start",
        "tao moi", "create", "moi", "du an"
    )
    private val G_ADD_MEDIA = listOf(
        "them", "add", "nhap", "import", "thu vien", "library", "album",
        "chon video", "chon anh", "chon tep", "media", "photos", "videos",
        "gallery", "tep cua toi", "my files", "dien thoai", "phone", "may anh",
        "tat ca", "all"
    )
    private val G_CONFIRM = listOf(
        "tiep", "next", "xong", "done", "hoan tat", "xac nhan", "confirm",
        "su dung", "use", "them vao", "add to", "ok", "dong y", "allow",
        "cho phep", "bat dau", "start", "tao", "create", "ap dung", "apply"
    )
    private val G_TEXT = listOf(
        "van ban", "text", "chu", "phu de", "caption", "tieu de", "title",
        "chu thich", "them chu", "text tool"
    )
    private val G_EXPORT = listOf(
        "xuat", "export", "luu video", "save video", "tai ve", "download",
        "luu", "save"
    )
    private val G_AUDIO = listOf("am thanh", "audio", "nhac", "music", "sound", "am nhac")
    private val G_FILTER = listOf(
        "bo loc", "filter", "hieu ung", "effect", "transition", "chuyen canh", "loc"
    )
    private val G_SPEED = listOf("toc do", "speed", "chinh toc do")
    private val G_CUT = listOf(
        "cat", "split", "chia", "trim", "xoa", "delete", "cat bot", "edit", "chinh sua"
    )
    private val G_PLAY = listOf("play", "phat", "xem truoc", "preview")

    /**
     * Nhãn trông như cấu hình kỹ thuật (URL, API key, endpoint...).
     * Tuyệt đối không được bấm vào — đây chính là thứ agent bấm nhầm ở 1.4.2.
     */
    private val JUNK_HINTS = listOf(
        "http://", "https://", "api.", "api key", "apikey", "openai", "gemini",
        "anthropic", "claude", "gpt-", "chat/completions", ".com/", "base url",
        "endpoint", "token", "bearer", "sk-", "model id", "model name"
    )

    /** Phần tử này có phải "rác kỹ thuật" không được bấm. */
    private fun isJunk(e: UiElement): Boolean {
        if (e.editable) return true
        val l = norm(e.label)
        if (l.isEmpty()) return false
        for (j in JUNK_HINTS) if (l.contains(j)) return true
        return false
    }

    // ── BỘ SO KHỚP THEO TỪ (LỖI D) ───────────────────────────────────────────
    /**
     * Nhãn có chứa `phrase` như MỘT CỤM TỪ LIỀN NHAU không.
     *
     * Khác hẳn `contains` cũ: `contains` khiến "dong" khớp "đóng vai chính"
     * và "cat" khớp "cát". Ở đây "dong" chỉ khớp khi nhãn có ĐÚNG từ "dong".
     */
    private fun hasPhrase(labelWords: List<String>, phrase: String): Boolean {
        val p = words(phrase)
        if (p.isEmpty() || labelWords.size < p.size) return false
        outer@ for (i in 0..(labelWords.size - p.size)) {
            for (j in p.indices) {
                if (labelWords[i + j] != p[j]) continue@outer
            }
            return true
        }
        return false
    }

    /** Nhãn có khớp một nhóm không. */
    private fun matches(label: String, group: List<String>): Boolean {
        val lw = words(label)
        if (lw.isEmpty()) return false
        for (k in group) if (hasPhrase(lw, k)) return true
        return false
    }

    /**
     * Nhãn có đủ ngắn để coi là một NÚT không (LỖI D).
     * Nút đóng thật: "Để sau", "Bỏ qua", "Đóng", "Không phải bây giờ".
     * Banner quảng cáo: "Bạn, thú cưng và nhiều nhân vật khác đóng vai chính...".
     */
    private fun looksLikeButton(label: String, maxWords: Int = 4, maxChars: Int = 30): Boolean {
        val n = norm(label)
        if (n.isEmpty()) return false
        if (n.length > maxChars) return false
        return words(label).size <= maxWords
    }

    private fun key(e: UiElement) = "tap:${e.id}:${norm(e.label).take(24)}"

    /**
     * Tìm phần tử khớp nhóm (LỖI E).
     * Tìm trong TẤT CẢ phần tử, ưu tiên phần tử clickable, nhưng không loại
     * phần tử không-clickable — vì trong CapCut chữ "Tạo dự án mới" thường
     * không mang cờ clickable, cờ đó nằm ở View cha.
     */
    private fun find(
        pool: List<UiElement>,
        group: List<String>,
        tried: Set<String>,
        requireButtonShape: Boolean = false
    ): UiElement? {
        val hits = pool.filter { e ->
            e.hasArea && !isJunk(e) && key(e) !in tried &&
                matches(e.label, group) &&
                (!requireButtonShape || looksLikeButton(e.label))
        }
        if (hits.isEmpty()) return null
        return hits.firstOrNull { it.clickable } ?: hits.first()
    }

    private fun tap(e: UiElement, thought: String): AgentDecision = AgentDecision(
        thought = thought,
        action = AgentDecision.ACT_TAP,
        id = e.id
    )

    /**
     * Nhận diện màn hình CapCut đang hiện (LỖI F) — chỉ để ghi vào log.
     * Giúp lần sau đọc nhật ký là biết ngay nó kẹt ở màn hình nào.
     */
    fun screenKind(snap: UiSnapshot): String {
        // SỬA 1.4.5: nhật ký 1.4.4 báo "Màn hình nhận ra: nhà CapCut (có nút Dự án
        // mới)" TRONG KHI đang ở app của chính mình — vì dòng nhật ký
        // "mục tiêu: Mở CapCut, tạo dự án mới…" nằm ngay trên màn hình và chứa
        // đúng cụm "du an moi". Giờ chỉ xét nhãn NGẮN, và bỏ qua chính dòng log.
        val labels = snap.elements
            .map { norm(it.label) }
            .filter { l ->
                l.isNotEmpty() && l.length <= 60 &&
                    !l.contains("muc tieu") && !l.contains("bat dau tu hanh") &&
                    !l.contains("tu kiem tra") && !l.contains("nhat ky")
            }
        val joined = labels.joinToString(" | ")
        return when {
            joined.contains("du an moi") || joined.contains("new project") ->
                "nhà CapCut (có nút Dự án mới)"
            joined.contains("xuat") || joined.contains("export") ->
                "trình dựng phim (có nút Xuất)"
            joined.contains("thu vien") || joined.contains("thu muc") ||
                joined.contains("tat ca") || joined.contains("all photos") ->
                "chọn media (thư viện)"
            joined.contains("dang xuat") || joined.contains("cai dat") ||
                joined.contains("settings") ->
                "cài đặt CapCut"
            else -> "chưa nhận ra"
        }
    }

    /**
     * ĐƯỜNG TẮT ĐỘ TIN CẬY CAO (thêm ở 1.4.5).
     *
     * Nhật ký 1.4.4 dừng ngay sau "Bước 1 · nhìn màn hình" — agent không treo vì
     * logic mà vì chờ mạng: mỗi bước gọi model, model trả 503, đổi 6 model, lặp
     * 3 lần. Trong khi đó những nút như "Tạo dự án mới" thì nhìn là biết ngay.
     *
     * Hàm này chỉ trả về kết quả khi màn hình có nút RẤT rõ ràng. Nếu có, agent
     * bấm luôn mà không cần mạng. Nếu không chắc, trả null để model quyết.
     */
    fun fastPath(goal: String, snap: UiSnapshot, tried: Set<String>): AgentDecision? {
        val all = snap.elements.filter { it.hasArea && it.enabled }
        if (all.isEmpty()) return null
        val kind = screenKind(snap)
        val tag = "[màn hình: $kind] "

        // 1. Nút đóng bảng phụ — phải ngắn và đúng từ.
        find(all, G_DISMISS, tried, requireButtonShape = true)?.let { e ->
            return tap(e, tag + "Có nút đóng bảng phụ (\"${e.label}\") — bấm để đi tiếp.")
        }

        // 2. Nhà CapCut: nút "Dự án mới" là bước bắt buộc, nhìn là biết.
        if (kind.startsWith("nhà CapCut")) {
            find(all, G_NEW_PROJECT, tried)?.let { e ->
                return tap(e, tag + "Đang ở nhà CapCut — bấm \"${e.label}\" để mở dự án mới.")
            }
        }

        // 3. Thư viện media: "Thêm"/"Tiếp" là bước bắt buộc.
        if (kind.startsWith("chọn media")) {
            find(all, G_CONFIRM, tried)?.let { e ->
                return tap(e, tag + "Đang ở thư viện — bấm \"${e.label}\" để đưa video vào dự án.")
            }
        }

        // 4. Trình dựng: nếu mục tiêu là xuất video thì nút Xuất là bước cuối.
        val g = norm(goal)
        if (kind.startsWith("trình dựng") && (g.contains("xuat") || g.contains("export"))) {
            find(all, G_EXPORT, tried)?.let { e ->
                return tap(e, tag + "Đang ở trình dựng — bấm \"${e.label}\" để xuất video.")
            }
        }

        return null
    }

    /**
     * Chọn hành động kế tiếp. KHÔNG BAO GIỜ trả về null.
     *
     * @param goal     mục tiêu người dùng viết
     * @param snap     ảnh chụp giao diện hiện tại
     * @param tried    các khoá hành động đã thử mà không có kết quả trên màn hình này
     * @param inCapCut có đang ở trong CapCut không
     */
    fun decide(
        goal: String,
        snap: UiSnapshot,
        tried: Set<String>,
        inCapCut: Boolean
    ): AgentDecision {

        // ── 0. Chưa vào CapCut thì mở CapCut ──────────────────────────────────
        if (!inCapCut) {
            return AgentDecision(
                thought = "Chưa ở trong CapCut — mở CapCut trước rồi mới chỉnh sửa được.",
                action = AgentDecision.ACT_LAUNCH,
                pkg = AutonomousAgent.DEFAULT_CAPCUT
            )
        }

        val kind = screenKind(snap)
        val tag = "[màn hình: $kind] "

        // ── 0b. Không đọc được phần tử nào → màn hình vẽ tay, phải chạm mù ────
        val all = snap.elements.filter { it.hasArea && it.enabled }
        if (all.isEmpty()) {
            val x = snap.screenWidth / 2
            val y = (snap.screenHeight * 0.92f).toInt()
            return AgentDecision(
                thought = tag + "Màn hình không có phần tử đọc được (canvas vẽ tay). " +
                    "Chạm vào vùng thanh dưới để tìm nút.",
                action = AgentDecision.ACT_TAP_XY,
                x = x,
                y = y
            )
        }

        // ── 1. Tắt bảng chặn đường (quảng cáo, đánh giá, cập nhật) ────────────
        // LỖI D: chỉ nhận ứng viên có HÌNH DẠNG NÚT (nhãn ngắn). Nhờ vậy banner
        // "Bạn, thú cưng và nhiều nhân vật khác đóng vai chính trong video" không
        // còn bị coi là nút "Đóng" nữa.
        find(all, G_DISMISS, tried, requireButtonShape = true)?.let { e ->
            return tap(e, tag + "Có nút đóng bảng phụ (\"${e.label}\") — bấm để đi tiếp.")
        }

        // ── 2. Ưu tiên việc mục tiêu nhắc tới ────────────────────────────────
        val g = norm(goal)
        val wanted = ArrayList<Pair<String, List<String>>>()
        if (g.contains("xuat") || g.contains("export") || g.contains("luu"))
            wanted.add("xuất video" to G_EXPORT)
        if (g.contains("chu") || g.contains("text") || g.contains("tieu de") ||
            g.contains("phu de") || g.contains("caption")
        ) wanted.add("thêm chữ" to G_TEXT)
        if (g.contains("nhac") || g.contains("am thanh") || g.contains("music") ||
            g.contains("audio")
        ) wanted.add("âm thanh" to G_AUDIO)
        if (g.contains("loc") || g.contains("hieu ung") || g.contains("filter") ||
            g.contains("chuyen canh")
        ) wanted.add("hiệu ứng" to G_FILTER)
        if (g.contains("toc do") || g.contains("speed")) wanted.add("tốc độ" to G_SPEED)
        if (g.contains("cat") || g.contains("trim") || g.contains("chia") ||
            g.contains("xoa")
        ) wanted.add("cắt/xoá" to G_CUT)
        if (g.contains("tao") || g.contains("moi") || g.contains("new") ||
            g.contains("du an")
        ) wanted.add("dự án mới" to G_NEW_PROJECT)
        if (g.contains("video") || g.contains("chen") || g.contains("nhap") ||
            g.contains("them")
        ) wanted.add("thêm media" to G_ADD_MEDIA)
        if (g.contains("xem") || g.contains("phat") || g.contains("preview"))
            wanted.add("xem trước" to G_PLAY)

        // Nếu đã qua màn hình nhà CapCut rồi thì đừng đi tìm "Dự án mới" nữa —
        // trên màn hình thư viện/trình dựng, chữ "dự án" xuất hiện lung tung và
        // sẽ khiến agent bấm nhầm. Chỉ tìm "Dự án mới" khi đang ở nhà CapCut.
        val wantedNow = if (kind.startsWith("chọn media") || kind.startsWith("trình dựng")) {
            wanted.filter { it.second !== G_NEW_PROJECT }
        } else {
            wanted
        }

        for ((what, group) in wantedNow) {
            find(all, group, tried)?.let { e ->
                return tap(e, tag + "Mục tiêu nhắc tới $what — bấm \"${e.label}\".")
            }
        }

        // ── 2b. MÀN HÌNH CHỌN MEDIA: chọn video rồi mới bấm "Thêm" ───────────
        // Đây chính là chỗ người dùng nói "không nhập được dự án". CapCut mở thư
        // viện, nhưng nút "Thêm" chỉ có tác dụng SAU KHI đã chọn ít nhất một video.
        // Thứ tự tự nhiên nhờ tập `tried`:
        //   bước 1: bấm "Thêm" (chưa chọn gì) → không có gì xảy ra
        //   bước 2: "Thêm" đã nằm trong `tried` → chuyển sang chọn ô video lớn nhất
        //   bước 3: màn hình đổi → `tried` xoá → bấm "Thêm" → vào được dự án
        if (kind.startsWith("chọn media")) {
            find(all, G_CONFIRM, tried)?.let { e ->
                return tap(e, tag + "Đang ở thư viện — bấm \"${e.label}\" để đưa video vào dự án.")
            }
        }

        // ── 3. Nút tiến tới rõ ràng ──────────────────────────────────────────
        find(all, G_CONFIRM, tried)?.let { e ->
            return tap(e, tag + "Có nút tiến tới rõ ràng (\"${e.label}\") — bấm để đi tiếp.")
        }
        // ── 4. Chọn video trong thư viện: ưu tiên ô ảnh lớn ──────────────────
        // LỖI B: loại ô nhập được và nhãn giống URL/API. LỖI D: loại ô có nhãn
        // là một câu dài (banner), chỉ nhận ô ảnh thật.
        val thumbs = all.filter { e ->
            e.hasArea && !isJunk(e) && key(e) !in tried &&
                e.width >= 120 && e.height >= 120 &&
                looksLikeButton(e.label, maxWords = 6, maxChars = 40) &&
                e.width.toFloat() / e.height in 0.3f..3.5f
        }
        if (thumbs.isNotEmpty()) {
            val best = thumbs.maxByOrNull { it.width.toLong() * it.height }
            if (best != null) {
                return tap(best, tag + "Đây là lưới ảnh/video — chọn ô lớn nhất (\"${best.label}\").")
            }
        }

        // ── 5. Thử một phần tử bấm được bất kỳ (nhưng vẫn phải là nút) ───────
        all.firstOrNull { e ->
            e.clickable && !isJunk(e) && key(e) !in tried &&
                looksLikeButton(e.label, maxWords = 6, maxChars = 40)
        }?.let { e ->
            return tap(e, tag + "Chưa có gì khớp rõ — thử \"${e.label}\" xem có mở ra gì không.")
        }

        // ── 6. Cuộn để tìm thêm ──────────────────────────────────────────────
        val scrollable = snap.scrollables().firstOrNull()
        if (scrollable != null) {
            return AgentDecision(
                thought = tag + "Hết nút thấy được — cuộn vùng \"${scrollable.label}\" để tìm thêm.",
                action = AgentDecision.ACT_SCROLL,
                id = scrollable.id,
                direction = "down"
            )
        }

        // ── 7. Bí thật ───────────────────────────────────────────────────────
        // LỖI C: đang ở trong CapCut thì TUYỆT ĐỐI không bấm back.
        return if (inCapCut) {
            val x = snap.screenWidth / 2
            val y = (snap.screenHeight * 0.55f).toInt()
            AgentDecision(
                thought = tag + "Trong CapCut nhưng chưa thấy nút bấm được — chạm vào vùng nội dung " +
                    "giữa màn hình để mở thêm tuỳ chọn (không bấm back để khỏi bị đá ra ngoài).",
                action = AgentDecision.ACT_TAP_XY,
                x = x,
                y = y
            )
        } else {
            AgentDecision(
                thought = tag + "Không còn gì bấm được trên màn hình này — lùi lại một bước để tìm đường khác.",
                action = AgentDecision.ACT_BACK
            )
        }
    }
}
