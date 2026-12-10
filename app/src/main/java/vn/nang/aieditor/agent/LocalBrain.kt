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
 * Đây KHÔNG phải kịch bản cứng: nó không đi theo thứ tự bước cố định, nó đọc
 * màn hình thật rồi chọn phần tử khớp nhất với mục tiêu, và bỏ qua những gì
 * đã thử mà không có kết quả.
 *
 * ── SỬA Ở 1.4.3 (từ log thật của người dùng OPPO CPH2577) ──────────────
 * Log cho thấy hai lỗi rất cụ thể:
 *
 *   LỖI A: `hit()` so khớp NGƯỢC quá lỏng. Nhãn "AI" (2 ký tự) bị coi là khớp
 *   với "khong phai bay gio" chỉ vì chuỗi đó CHỨA "ai" (trong "phAI"). Kết quả:
 *   agent tưởng tab "AI" là nút đóng quảng cáo và bấm nó liên tục.
 *   → Sửa: so khớp ngược chỉ khi nhãn dài >= 5 ký tự.
 *
 *   LỖI B: heuristic "ô lớn nhất là thumbnail video" bấm trúng ô địa chỉ API
 *   "https://api.openai.com/v1/chat/completions" trong tab AI của chính app.
 *   → Sửa: loại bỏ mọi phần tử nhập được (editable) và mọi nhãn trông như
 *   URL/API key khỏi mọi danh sách ứng viên.
 *
 *   LỖI C: khi đã vào CapCut mà màn hình chưa có nút bấm được, nó bấm BACK —
 *   tức là tự đá mình ra khỏi CapCut, rồi lại lọt về app của mình. Vòng lặp
 *   không bao giờ thoát. → Sửa: ở trong CapCut thì KHÔNG BAO GIỜ bấm back;
 *   thay vào đó chạm vào vùng nội dung hoặc chờ màn hình tải xong.
 */
object LocalBrain {

    // ── Chuẩn hoá tiếng Việt: bỏ dấu, đ→d, lowercase ──────────────────────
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

    // ── Nhóm nhãn ─────────────────────────────────────────────────────────
    // Chỉ dùng để NHẬN DIỆN, không phải để đi theo thứ tự.
    private val G_DISMISS = listOf(
        "de sau", "later", "bo qua", "skip", "not now", "khong phai bay gio",
        "dong", "close", "tam an", "hieu roi", "got it", "khong cam on", "no thanks",
        "khong cho phep", "deny", "huy", "cancel"
    )
    private val G_NEW_PROJECT = listOf(
        "du an moi", "new project", "tao du an", "create project", "create new",
        "bat dau tao", "start creating", "new video", "video moi", "tao video",
        "create video", "du an trong", "blank project", "bat dau", "start",
        "tao moi", "create", "moi"
    )
    private val G_ADD_MEDIA = listOf(
        "them", "add", "nhap", "import", "thu vien", "library", "album",
        "chon video", "chon anh", "chon tep", "media", "photos", "videos",
        "gallery", "tep cua toi", "my files", "dien thoai", "phone", "may anh"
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

    /** Nhãn có khớp một nhóm không (so khớp hai chiều, đã bỏ dấu). */
    private fun hit(label: String, group: List<String>): Boolean {
        val l = norm(label)
        if (l.isEmpty()) return false
        for (k in group) {
            if (l == k) return true
            if (l.contains(k)) return true
            // So khớp NGƯỢC chỉ khi nhãn đủ dài — tránh "AI" khớp "phAI".
            if (l.length >= 5 && k.contains(l)) return true
        }
        return false
    }

    private fun pick(
        list: List<UiElement>,
        group: List<String>,
        tried: Set<String>
    ): UiElement? = list.firstOrNull { e ->
        hit(e.label, group) && e.hasArea && !isJunk(e) && key(e) !in tried
    }

    private fun key(e: UiElement) = "tap:${e.id}:${norm(e.label).take(24)}"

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

        // ── 0. Chưa vào CapCut thì mở CapCut ─────────────────────────────
        if (!inCapCut) {
            return AgentDecision(
                thought = "Chưa ở trong CapCut — mở CapCut trước rồi mới chỉnh sửa được.",
                action = AgentDecision.ACT_LAUNCH,
                pkg = AutonomousAgent.DEFAULT_CAPCUT
            )
        }

        // ── 0b. Không đọc được phần tử nào → màn hình vẽ tay, phải chạm mù ──
        val all = snap.elements.filter { it.hasArea && it.enabled }
        val clickables = all.filter { it.clickable && !isJunk(it) }
        if (all.isEmpty()) {
            val x = snap.screenWidth / 2
            val y = (snap.screenHeight * 0.92f).toInt()
            return AgentDecision(
                thought = "Màn hình không có phần tử đọc được (canvas vẽ tay). " +
                    "Chạm vào vùng thanh dưới để tìm nút.",
                action = AgentDecision.ACT_TAP_XY,
                x = x,
                y = y
            )
        }

        // ── 1. Tắt bảng chặn đường (quảng cáo, đánh giá, cập nhật) ────────
        pick(clickables, G_DISMISS, tried)?.let { e ->
            return AgentDecision(
                thought = "Có bảng phụ đang chặn (\"${e.label}\") — đóng nó để đi tiếp.",
                action = AgentDecision.ACT_TAP,
                id = e.id
            )
        }

        val g = norm(goal)

        // ── 2. Ưu tiên theo mục tiêu người dùng ──────────────────────────
        // Thứ tự nhóm được suy ra TỪ MỤC TIÊU, không phải từ kịch bản.
        val wanted = ArrayList<List<String>>()
        if (g.contains("xuat") || g.contains("export") || g.contains("luu")) wanted.add(G_EXPORT)
        if (g.contains("chu") || g.contains("text") || g.contains("tieu de") ||
            g.contains("phu de") || g.contains("caption")
        ) wanted.add(G_TEXT)
        if (g.contains("nhac") || g.contains("am thanh") || g.contains("music") ||
            g.contains("audio")
        ) wanted.add(G_AUDIO)
        if (g.contains("loc") || g.contains("hieu ung") || g.contains("filter") ||
            g.contains("chuyen canh")
        ) wanted.add(G_FILTER)
        if (g.contains("toc do") || g.contains("speed")) wanted.add(G_SPEED)
        if (g.contains("cat") || g.contains("trim") || g.contains("chia") ||
            g.contains("xoa")
        ) wanted.add(G_CUT)
        if (g.contains("tao") || g.contains("moi") || g.contains("new") ||
            g.contains("du an")
        ) wanted.add(G_NEW_PROJECT)
        if (g.contains("video") || g.contains("chen") || g.contains("nhap") ||
            g.contains("them")
        ) wanted.add(G_ADD_MEDIA)
        if (g.contains("xem") || g.contains("phat") || g.contains("preview")) wanted.add(G_PLAY)

        for (group in wanted) {
            pick(clickables, group, tried)?.let { e ->
                return AgentDecision(
                    thought = "Mục tiêu nhắc tới việc này — bấm \"${e.label}\".",
                    action = AgentDecision.ACT_TAP,
                    id = e.id
                )
            }
        }

        // ── 3. Nút xác nhận / tiến tới ───────────────────────────────────
        pick(clickables, G_CONFIRM, tried)?.let { e ->
            return AgentDecision(
                thought = "Có nút tiến tới rõ ràng (\"${e.label}\") — bấm để đi tiếp.",
                action = AgentDecision.ACT_TAP,
                id = e.id
            )
        }

        // ── 4. Chọn video trong thư viện: ưu tiên ô ảnh lớn ──────────────
        // Chỉ xét phần tử KHÔNG nhập được và KHÔNG giống URL/API (xem LỖI B).
        val thumbs = clickables.filter {
            it.width >= 120 && it.height >= 120 && key(it) !in tried
        }
        if (thumbs.isNotEmpty()) {
            val best = thumbs.maxByOrNull { it.width.toLong() * it.height }
            if (best != null) {
                return AgentDecision(
                    thought = "Đây là lưới ảnh/video — chọn ô lớn nhất (\"${best.label}\").",
                    action = AgentDecision.ACT_TAP,
                    id = best.id
                )
            }
        }

        // ── 5. Còn phần tử bấm được chưa thử → thử nốt ───────────────────
        clickables.firstOrNull { key(it) !in tried }?.let { e ->
            return AgentDecision(
                thought = "Chưa có gì khớp rõ — thử \"${e.label}\" xem có mở ra gì không.",
                action = AgentDecision.ACT_TAP,
                id = e.id
            )
        }

        // ── 6. Hết nút để bấm → cuộn để lộ thêm ──────────────────────────
        val scrollable = snap.scrollables().firstOrNull()
        if (scrollable != null) {
            return AgentDecision(
                thought = "Hết nút thấy được — cuộn vùng \"${scrollable.label}\" để tìm thêm.",
                action = AgentDecision.ACT_SCROLL,
                id = scrollable.id,
                direction = "down"
            )
        }

        // ── 7. Bí thật ───────────────────────────────────────────────────
        // QUAN TRỌNG (LỖI C): đang ở trong CapCut thì TUYỆT ĐỐI không bấm back —
        // back sẽ đá mình ra khỏi CapCut và vòng lặp quay về app của mình mãi mãi.
        // Thay vào đó: chạm vào vùng nội dung giữa màn hình (nơi CapCut hay đặt
        // nút "Tạo dự án mới" / "Nhập video"), hoặc chờ màn hình tải xong.
        return if (inCapCut) {
            val x = snap.screenWidth / 2
            val y = (snap.screenHeight * 0.55f).toInt()
            AgentDecision(
                thought = "Trong CapCut nhưng chưa thấy nút bấm được — chạm vào vùng nội dung " +
                    "giữa màn hình để mở thêm tuỳ chọn (không bấm back để khỏi bị đá ra ngoài).",
                action = AgentDecision.ACT_TAP_XY,
                x = x,
                y = y
            )
        } else {
            AgentDecision(
                thought = "Không còn gì bấm được trên màn hình này — lùi lại một bước để tìm đường khác.",
                action = AgentDecision.ACT_BACK
            )
        }
    }
}
