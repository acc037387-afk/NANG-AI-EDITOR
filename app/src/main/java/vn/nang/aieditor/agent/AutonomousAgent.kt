package vn.nang.aieditor.agent

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import vn.nang.aieditor.ai.AiMessage
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.Capabilities
import vn.nang.aieditor.capcut.CapCutAccessibilityService
import java.io.ByteArrayOutputStream
import java.io.File

/** Một bước đã thực hiện, dùng cho nhật ký và cho chính AI đọc lại. */
data class AgentStep(
    val index: Int,
    val thought: String,
    val action: String,
    val result: String,
    val screenChanged: Boolean
)

data class AgentOutcome(
    val ok: Boolean,
    val summary: String,
    val steps: List<AgentStep>,
    val reason: String = ""
)

/**
 * TÁC NHÂN TỰ HÀNH.
 *
 * Khác hoàn toàn `CapCutAgent.runPlan()`: không có danh sách bước, không có nhãn cứng.
 * Mỗi vòng lặp:
 *
 *   1. ĐỌC   — chụp toàn bộ cây giao diện thành danh sách phần tử #id (+ ảnh nếu có vision)
 *   2. NGHĨ  — gửi mục tiêu + màn hình + lịch sử + bài học cho LLM, nhận về MỘT hành động
 *   3. LÀM   — thực thi hành động đó
 *   4. KIỂM   — so chữ ký màn hình trước/sau để biết hành động có tác dụng thật không
 *   5. SỬA   — nếu không tác dụng: đánh dấu "ngõ cụt", bơm gợi ý, buộc đổi chiến lược
 *
 * Đây là điểm khác biệt cốt lõi so với bản 1.3.x: agent không "đi theo luật", nó
 * quan sát — hành động — kiểm chứng — thích ứng, giống người dùng thật thao tác.
 */
class AutonomousAgent(
    private val context: Context,
    private val router: AiRouter
) {

    @Volatile var running: Boolean = false
        private set

    @Volatile var stepByStep: Boolean = false
    @Volatile var useVision: Boolean = true

    @Volatile private var stopRequested: Boolean = false
    @Volatile private var gate: CompletableDeferred<Unit>? = null

    @Volatile var lastStatus: String = ""

    /** Ảnh gần nhất có được đánh số ô (Set-of-Mark) hay không — để UI nhắc người dùng. */
    @Volatile var lastShotMarked: Boolean = false
        private set

    /** Số lần liên tiếp KHÔNG mở được CapCut. Quá 2 lần thì báo rõ thay vì lặp vô hạn. */
    @Volatile private var launchFailedStreak: Int = 0

    val isWaiting: Boolean get() = gate != null

    fun continueNow() {
        gate?.complete(Unit)
    }

    fun stop() {
        stopRequested = true
        gate?.complete(Unit)
    }

    // ────────────────────────────────────────────────────────────────────────
    // VÒNG LẶP CHÍNH
    // ────────────────────────────────────────────────────────────────────────

    suspend fun run(
        goal: String,
        maxSteps: Int = 30,
        onEvent: (String) -> Unit = {}
    ): AgentOutcome = withContext(Dispatchers.Default) {
        if (running) {
            return@withContext AgentOutcome(false, "Đang có phiên chạy", emptyList(), "bận")
        }
        running = true
        stopRequested = false

        val steps = ArrayList<AgentStep>()
        val memory = AgentMemory.load(context)
        val repeatCount = HashMap<String, Int>()
        var noEffectStreak = 0
        var lastActionKey = ""

        // Tập hành động đã thử mà KHÔNG có kết quả trên màn hình hiện tại.
        // Được xoá mỗi khi màn hình đổi — vì sang màn hình mới thì phần tử cũ không còn.
        val tried = HashSet<String>()
        var triedForSignature = ""
        var inCapCut = false

        fun emit(line: String) {
            lastStatus = line
            onEvent(line)
        }

        try {
            val svc = CapCutAccessibilityService.instance
                ?: return@withContext AgentOutcome(
                    false, "Trợ năng chưa bật", steps, "CapCutAccessibilityService.instance = null"
                )

            emit("Bắt đầu tự hành · mục tiêu: ${goal.take(120)}")

            // ── Mở CapCut ngay từ đầu ───────────────────────────────────────
            // Trước đây agent phải tự nghĩ ra việc mở CapCut; nếu model im lặng thì
            // nó đứng ngay ở màn hình NANG AI và chạm vào chính app mình.
            val firstSnap = ScreenReader.capture(svc)
            if (!CapCutAccessibilityService.isCapCutPackage(firstSnap.packageName)) {
                emit("Chưa ở CapCut (đang thấy: ${firstSnap.packageName.ifBlank { "?" }}) — mở CapCut…")
                val launched = launchCapCut()
                emit(if (launched) "Đã gửi lệnh mở CapCut — chờ 2.5s" else "KHÔNG mở được CapCut trên máy này")
                delay(2500)
            } else {
                emit("Đang ở sẵn trong CapCut — bắt đầu quan sát")
            }

            for (i in 1..maxSteps) {
                if (stopRequested) {
                    return@withContext AgentOutcome(false, "Đã dừng theo yêu cầu", steps, "người dùng dừng")
                }

                val snapshot = ScreenReader.capture(svc)
                inCapCut = CapCutAccessibilityService.isCapCutPackage(snapshot.packageName)

                // ── CHỐT CHẶN 1.4.3 ──────────────────────────────────────────
                // Nếu màn hình đang hiện CHÍNH APP NÀY thì tuyệt đối không được
                // bấm vào. Đó chính là lỗi 1.4.2: agent tưởng app của mình là
                // CapCut nên bấm tab "AI" rồi bấm vào ô địa chỉ API OpenAI.
                // Đúng như người dùng mô tả: "cứ ấn vào api không vào app capcut".
                if (CapCutAccessibilityService.isOwnPackage(snapshot.packageName)) {
                    emit("Bước $i · đang ở app của chính mình — không bấm vào, mở CapCut…")
                    val ok = launchCapCutTracked()
                    emit(if (ok) "   → đã gửi lệnh mở CapCut, chờ 2.5s" else "   ✗ KHÔNG mở được CapCut trên máy này")
                    if (!ok && launchFailedStreak >= 2) {
                        return@withContext capCutMissing(steps, snapshot.packageName)
                    }
                    delay(2500)
                    continue
                }
                if (snapshot.packageName.isBlank()) {
                    emit("Bước $i · chưa đọc được cửa sổ nào (màn hình đang chuyển) — chờ 800ms")
                    delay(800)
                    continue
                }
                if (!inCapCut) {
                    emit("Bước $i · đang ở app khác (${snapshot.packageName}) — quay về CapCut")
                    val back = launchCapCutTracked()
                    if (!back && launchFailedStreak >= 2) {
                        return@withContext capCutMissing(steps, snapshot.packageName)
                    }
                    delay(1500)
                    continue
                }

                if (snapshot.signature != triedForSignature) {
                    tried.clear()
                    triedForSignature = snapshot.signature
                }
                emit(
                    "Bước $i · nhìn màn hình: ${snapshot.elements.size} phần tử, " +
                        "${snapshot.windowCount} cửa sổ, pkg=${snapshot.packageName.ifBlank { "?" }}" +
                        if (inCapCut) " [CapCut]" else " [ngoài CapCut]"
                )

                if (stepByStep) {
                    emit("⏸ Chờ bạn bấm “Bước tiếp” (bước $i)")
                    val g = CompletableDeferred<Unit>()
                    gate = g
                    g.await()
                    gate = null
                    if (stopRequested) {
                        return@withContext AgentOutcome(false, "Đã dừng theo yêu cầu", steps, "người dùng dừng")
                    }
                }

                // Báo cho người dùng biết đang làm gì — nếu phải chờ model thì họ
                // thấy "đang hỏi model…" thay vì màn hình đứng im (lỗi 1.4.4).
                emit("Bước $i · đang quyết định…")
                val decision = decide(
                    goal, snapshot, steps, memory, noEffectStreak, i, maxSteps,
                    tried = tried, inCapCut = inCapCut
                )
                if (decision.thought.isNotBlank()) emit("🧠 ${decision.thought.take(200)}")

                // ── Ghi nhớ bài học ────────────────────────────────────────
                if (decision.isNote) {
                    val saved = memory.addNote(decision.note ?: decision.thought)
                    emit(if (saved) "📝 đã ghi nhớ bài học" else "📝 bài học đã có, bỏ qua")
                    steps.add(AgentStep(i, decision.thought, "note", "ghi nhớ", false))
                    continue
                }

                // ── Kết thúc ───────────────────────────────────────────────
                if (decision.action == AgentDecision.ACT_DONE) {
                    val msg = decision.summary?.takeIf { it.isNotBlank() } ?: "Hoàn thành mục tiêu"
                    emit("✅ $msg")
                    return@withContext AgentOutcome(true, msg, steps)
                }
                if (decision.action == AgentDecision.ACT_FAIL) {
                    val msg = decision.reason?.takeIf { it.isNotBlank() } ?: "Không làm được"
                    emit("❌ $msg")
                    return@withContext AgentOutcome(false, msg, steps, msg)
                }

                // ── Chống lặp vô ích ──────────────────────────────────────
                val key = actionKeyOf(decision)
                val times = repeatCount[key] ?: 0
                if (times >= 3) {
                    emit("⛔ Đã thử “${decision.describe()}” 3 lần mà không tiến — bỏ qua, buộc đổi cách")
                    memory.markDeadEnd(key, "lặp 3 lần vô ích")
                    steps.add(AgentStep(i, decision.thought, decision.action, "bị chặn vì lặp", false))
                    noEffectStreak++
                    continue
                }
                repeatCount[key] = times + 1

                emit("▶ ${decision.describe()}")

                val result = execute(decision, snapshot, svc)
                emit("   → $result")

                val expectsChange = decision.action in CHANGE_ACTIONS
                val newSig = settle(svc, snapshot.signature)
                val changed = newSig != snapshot.signature

                if (expectsChange && !changed) {
                    noEffectStreak++
                    memory.markDeadEnd(key, "không đổi màn hình")
                    // Ghi vào sổ "đã thử vô ích" để bộ não cục bộ không chọn lại đúng chỗ đó.
                    tried.add(key)
                    decision.id?.let { id ->
                        snapshot.byId(id)?.let { el ->
                            tried.add("tap:$id:${LocalBrain.norm(el.label).take(24)}")
                        }
                    }
                    emit("   ⚠ màn hình KHÔNG đổi (${noEffectStreak} lần liên tiếp)")
                } else if (changed) {
                    noEffectStreak = 0
                    emit("   ✓ màn hình đã đổi")
                }
                lastActionKey = key

                steps.add(
                    AgentStep(
                        index = i,
                        thought = decision.thought,
                        action = decision.describe(),
                        result = result,
                        screenChanged = changed
                    )
                )
            }

            return@withContext AgentOutcome(
                false,
                "Hết $maxSteps bước mà chưa xong",
                steps,
                "vượt hạn mức bước"
            )
        } catch (e: Exception) {
            emit("💥 Lỗi: ${e.message}")
            return@withContext AgentOutcome(false, "Lỗi: ${e.message}", steps, e.message ?: "exception")
        } finally {
            running = false
            gate = null
            stopRequested = false
        }
    }

    // ────────────────────────────────────────────────────────────────────────
    // NGHĨ — gọi LLM
    // ────────────────────────────────────────────────────────────────────────

    private suspend fun decide(
        goal: String,
        snapshot: UiSnapshot,
        steps: List<AgentStep>,
        memory: AgentMemory,
        noEffectStreak: Int,
        index: Int,
        maxSteps: Int,
        tried: Set<String>,
        inCapCut: Boolean
    ): AgentDecision {
        // ── SỬA 1.4.5: ĐƯỜNG TẮT, KHÔNG CẦN MẠNG ────────────────────────────
        // Nhật ký 1.4.4 dừng ngay sau "Bước 1 · nhìn màn hình". Nguyên nhân không
        // phải logic sai mà là TREO MẠNG: mỗi bước gọi vision (22s) rồi gọi model
        // 3 lần, mỗi lần đổi tối đa 6 model Gemini. Gemini trả 503 liên tục nên
        // một bước có thể chờ hàng chục phút — người dùng thấy app "đứng im".
        //
        // Giờ: nếu màn hình có nút RẤT rõ ràng (Tạo dự án mới / Thêm / Xuất /
        // Đóng bảng phụ) thì bấm luôn. Chỉ khi màn hình mơ hồ mới hỏi model.
        LocalBrain.fastPath(goal, snapshot, tried)?.let { fast ->
            lastStatus = "Bấm ngay theo màn hình: ${fast.thought.take(120)}"
            return fast
        }

        val prompt = buildPrompt(goal, snapshot, steps, memory, noEffectStreak, index, maxSteps)

        // Ngân sách thời gian cho MỌI lời gọi mạng ở bước này. Hết giờ thì dùng
        // bộ não cục bộ — thà hành động theo nhãn màn hình còn hơn treo.
        val deadline = System.currentTimeMillis() + NET_BUDGET_MS

        // Ưu tiên provider nhìn được ảnh: canvas / dòng thời gian của CapCut không có node,
        // chỉ ảnh mới cho AI biết phải chạm vào đâu.
        val visionReady = router.candidates(Capabilities.VISION).any { it.vision }
        var lastError = ""
        if (useVision && visionReady) {
            val b64 = grabScreenshot()
            if (b64 != null) {
                lastStatus = "Đang gửi ảnh màn hình cho model…"
                val res = runCatching {
                    withTimeoutOrNull(remaining(deadline)) {
                        router.see(Capabilities.VISION, prompt, b64)
                    } ?: throw IllegalStateException("hết thời gian chờ vision")
                }
                val raw = res.getOrNull()
                AgentDecision.parse(raw.orEmpty())?.let { return it }
                if (res.isFailure) {
                    lastError = res.exceptionOrNull()?.message.orEmpty()
                } else if (!raw.isNullOrBlank()) {
                    lastStatus = "Vision trả về không đọc được: ${raw.take(160)}"
                }
            }
        }

        // Chế độ chỉ đọc cây giao diện (không cần ảnh).
        // ── SỬA 1.4.3: thử lại khi model tạm lỗi (503 / 429 / quá tải) ──
        // Log thật của người dùng cho thấy Gemini trả HTTP 503
        // "This model is currently experiencing high demand" ở MỌI bước, nên
        // agent rơi hết vào bộ não cục bộ. 503 là lỗi TẠM THỜI — phải chờ
        // rồi thử lại, không được bỏ cuộc ngay ở lần gọi đầu.
        var lastRaw = ""
        for (attempt in 0 until 3) {
            // Hết ngân sách thì dừng thử, dùng bộ não cục bộ.
            val left = remaining(deadline)
            if (left < 3000L) {
                lastStatus = "Hết ngân sách chờ model ở bước này — dùng bộ não cục bộ"
                break
            }
            val extra = when (attempt) {
                0 -> ""
                1 -> "\n\nLẦN TRƯỚC SAI ĐỊNH DẠNG. Chỉ trả về MỘT object JSON đúng schema, không kèm chữ nào khác."
                else -> "\n\nCHỈ TRẢ VỀ JSON. Không giải thích. Không markdown."
            }
            lastStatus = "Đang hỏi model (lần ${attempt + 1}/3, còn ${left / 1000}s)…"
            val res = runCatching {
                withTimeoutOrNull(left) {
                    router.ask(
                        Capabilities.PLAN,
                        listOf(AiMessage("user", prompt + extra)),
                        SYSTEM_PROMPT,
                        jsonMode = true
                    )
                } ?: throw IllegalStateException("hết thời gian chờ model")
            }
            val raw = res.getOrNull()
            lastRaw = raw.orEmpty()
            AgentDecision.parse(lastRaw)?.let { return it }

            if (res.isFailure) {
                lastError = res.exceptionOrNull()?.message.orEmpty()
                if (isTransient(lastError)) {
                    val waitMs = minOf(1200L * (attempt + 1), maxOf(0L, remaining(deadline) - 2000L))
                    if (waitMs > 0) delay(waitMs)
                    continue
                }
            }
        }

        // ── LƯỚI AN TOÀN ──
        // Model im lặng / trả rác / hết hạn mức ⇒ KHÔNG được đứng im.
        // Bộ não cục bộ luôn đưa ra một hành động thật dựa trên nhãn màn hình.
        val why = when {
            lastError.isNotBlank() && isTransient(lastError) ->
                "model quá tải (${lastError.take(60)})"
            lastError.isNotBlank() -> "model lỗi (${lastError.take(60)})"
            lastRaw.isBlank() -> "model không trả lời"
            else -> "model trả về không đúng JSON"
        }
        lastStatus = "⚠ $why — dùng bộ não cục bộ để vẫn hành động"
        val local = LocalBrain.decide(goal, snapshot, tried, inCapCut)
        return local.copy(
            thought = "[cục bộ] ${local.thought} (lý do: $why)",
            raw = lastRaw
        )
    }

    /** Lỗi tạm thời của nhà cung cấp — chờ rồi thử lại được. */
    private fun isTransient(msg: String): Boolean {
        val m = msg.lowercase()
        return m.contains("503") || m.contains("429") || m.contains("502") ||
            m.contains("504") || m.contains("unavailable") || m.contains("high demand") ||
            m.contains("overload") || m.contains("timeout") || m.contains("timed out") ||
            m.contains("rate limit") || m.contains("hết thời gian")
    }

    /** Thời gian còn lại trong ngân sách của bước này (ms, không âm). */
    private fun remaining(deadline: Long): Long =
        maxOf(0L, deadline - System.currentTimeMillis())

    private fun buildPrompt(
        goal: String,
        snapshot: UiSnapshot,
        steps: List<AgentStep>,
        memory: AgentMemory,
        noEffectStreak: Int,
        index: Int,
        maxSteps: Int
    ): String = buildString {
        append("MỤC TIÊU: ").append(goal).append("\n\n")
        append(snapshot.toPrompt()).append('\n')

        // ── SỬA 2.0.0: nhắc model cách đọc ảnh có ĐÁNH SỐ Ô (Set-of-Mark) ──────────
        // Khi cây node nghèo, ảnh gửi kèm đã được vẽ số hiệu #id + lưới toạ độ. Không
        // nói rõ thì model tưởng đó là nội dung app rồi bấm theo chữ trên ảnh.
        if (MarkOverlay.shouldMark(snapshot)) {
            append("ẢNH GỬI KÈM ĐÃ ĐƯỢC ĐÁNH SỐ Ô (Set-of-Mark).\n")
            append("- Mỗi khung xanh là một phần tử; số trong ô xanh là #id dùng trong JSON.\n")
            append("- Khung xám gạch chéo = phần tử bị TẮT, đừng bấm.\n")
            append("- Lưới trắng có nhãn số = toạ độ THẬT của máy (dùng cho tap_xy).\n")
            append("- Ưu tiên {\"action\":\"tap\",\"id\":N}. Chỉ dùng tap_xy khi vùng cần bấm ")
                .append("không có khung nào (canvas, dòng thời gian, thanh trượt).\n\n")
        }

        if (steps.isNotEmpty()) {
            append("LỊCH SỬ BẠN ĐÃ LÀM (cũ → mới):\n")
            steps.takeLast(10).forEach { s ->
                append(s.index).append(". ")
                if (s.thought.isNotBlank()) append(s.thought.take(90)).append(" → ")
                append(s.action).append(" ⇒ ").append(s.result.take(80))
                append(if (s.screenChanged) " [màn hình ĐỔI]" else " [màn hình KHÔNG đổi]")
                append('\n')
            }
            append('\n')
        }

        val notes = memory.summaryForPrompt()
        if (notes.isNotBlank()) {
            append("BÀI HỌC TỪ CÁC LẦN TRƯỚC:\n").append(notes).append("\n\n")
        }

        if (noEffectStreak >= 2) {
            append("⚠ CẢNH BÁO: ").append(noEffectStreak)
                .append(" hành động liên tiếp KHÔNG làm màn hình đổi. Bạn BẮT BUỘC phải đổi chiến lược")
                .append(" hoàn toàn khác: chạm toạ độ khác, cuộn vùng khác, bấm nút quay lại, ")
                .append("hoặc thử một phần tử chưa từng thử. Đừng lặp lại hành động cũ.\n\n")
        }

        append("Bạn còn ").append(maxSteps - index + 1).append(" bước. Hãy chọn ĐÚNG MỘT hành động tiếp theo.\n")
    }

    // ────────────────────────────────────────────────────────────────────────
    // LÀM — thực thi
    // ────────────────────────────────────────────────────────────────────────

    /**
     * Node đọc ở lượt trước còn dùng được không?
     *
     * SỬA 2.0.0 (LỖI M): `AccessibilityNodeInfo` là ảnh chụp cây view tại một thời điểm.
     * CapCut vẽ lại dòng thời gian liên tục nên node có thể đã bị thu hồi. Bấm vào node
     * chết thì `performAction` trả false **không kèm lỗi** — agent tưởng mình đã bấm.
     * Ta refresh rồi kiểm tra ba thứ: còn tồn tại, còn nhìn thấy, khung không lệch quá xa.
     */
    private fun nodeAlive(node: AccessibilityNodeInfo, el: UiElement): Boolean {
        val refreshed = runCatching { node.refresh() }.getOrDefault(false)
        if (!refreshed) return false
        val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
        if (!visible) return false
        val r = android.graphics.Rect()
        val got = runCatching { node.getBoundsInScreen(r) }.isSuccess
        if (!got) return false
        if (r.width() <= 0 || r.height() <= 0) return false
        // Lệch tâm quá 25% màn hình ⇒ đây không còn là phần tử đã đọc.
        val dx = kotlin.math.abs((r.left + r.right) / 2 - el.cx)
        val dy = kotlin.math.abs((r.top + r.bottom) / 2 - el.cy)
        val limitX = maxOf(80, el.width)
        val limitY = maxOf(80, el.height)
        return dx <= limitX && dy <= limitY
    }

    private suspend fun execute(
        d: AgentDecision,
        snap: UiSnapshot,
        svc: CapCutAccessibilityService
    ): String {
        return when (d.action) {

            AgentDecision.ACT_TAP -> {
                val el = d.id?.let { snap.byId(it) }
                    ?: return "không có phần tử #${d.id} trên màn hình này"
                if (!el.hasArea) return "phần tử #${el.id} có kích thước 0 — không chạm được"
                val node = el.node
                // ── SỬA 2.0.0: kiểm tra node còn SỐNG trước khi bấm ──────────────────
                // LỖI M: CapCut vẽ lại RecyclerView liên tục; node đọc ở bước trước có thể
                // đã bị thu hồi (isVisibleToUser=false, bounds rỗng) nên clickNodeVerified
                // trả false trong im lặng → màn hình không đổi → agent tưởng "ngõ cụt".
                // Giờ: refresh + so khung; nếu node chết thì bấm thẳng theo toạ độ đã đọc.
                val alive = node != null && nodeAlive(node, el)
                val clicked = if (alive) {
                    runCatching { svc.clickNodeVerified(node!!) }.getOrDefault(false)
                } else false
                if (clicked) {
                    "đã bấm #${el.id} \"${el.label}\""
                } else {
                    val why = if (node != null && !alive) "node đã cũ, " else ""
                    val tapped = svc.tapAt(el.cx, el.cy)
                    if (tapped) "${why}bấm theo toạ độ #${el.id} (${el.cx},${el.cy})"
                    else "bấm THẤT BẠI #${el.id} — ${CapCutAccessibilityService.lastGestureError ?: "không rõ"}"
                }
            }

            AgentDecision.ACT_TAP_XY -> {
                val x = d.x ?: return "thiếu toạ độ x"
                val y = d.y ?: return "thiếu toạ độ y"
                val cx = x.coerceIn(0, snap.screenWidth - 1)
                val cy = y.coerceIn(0, snap.screenHeight - 1)
                if (svc.tapAt(cx, cy)) "đã chạm ($cx,$cy)" else "chạm ($cx,$cy) THẤT BẠI"
            }

            AgentDecision.ACT_LONG_PRESS -> {
                val x = d.x ?: (d.id?.let { snap.byId(it)?.cx }) ?: return "thiếu toạ độ"
                val y = d.y ?: (d.id?.let { snap.byId(it)?.cy }) ?: return "thiếu toạ độ"
                if (svc.longPressAt(x, y)) "đã nhấn giữ ($x,$y)" else "nhấn giữ thất bại"
            }

            AgentDecision.ACT_SWIPE -> {
                val x1 = d.x1 ?: return "thiếu x1"
                val y1 = d.y1 ?: return "thiếu y1"
                val x2 = d.x2 ?: return "thiếu x2"
                val y2 = d.y2 ?: return "thiếu y2"
                val ms = (d.durationMs ?: 320).coerceIn(80, 3000).toLong()
                if (svc.swipeFromTo(x1, y1, x2, y2, ms)) "đã vuốt ($x1,$y1)→($x2,$y2)"
                else "vuốt thất bại"
            }

            AgentDecision.ACT_TYPE -> {
                val text = d.text ?: return "thiếu nội dung cần nhập"
                val node = d.id?.let { snap.byId(it)?.node }
                var ok = false
                if (node != null) {
                    runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
                    val args = Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text
                        )
                    }
                    ok = runCatching {
                        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    }.getOrDefault(false)
                }
                if (!ok) ok = svc.setTextInAnyField(text)
                if (ok) "đã nhập \"${text.take(40)}\"" else "không nhập được chữ"
            }

            AgentDecision.ACT_SCROLL -> {
                val forward = (d.direction ?: "down").lowercase() in
                    setOf("down", "xuong", "xuống", "forward", "tien", "tiến", "phai", "phải", "right")
                val el = d.id?.let { snap.byId(it) } ?: snap.scrollables().firstOrNull()
                if (el == null || el.node == null) {
                    val w = snap.screenWidth
                    val h = snap.screenHeight
                    val x = w / 2
                    val ok = if (forward) {
                        svc.swipeFromTo(x, (h * 0.72f).toInt(), x, (h * 0.34f).toInt(), 300)
                    } else {
                        svc.swipeFromTo(x, (h * 0.34f).toInt(), x, (h * 0.72f).toInt(), 300)
                    }
                    return if (ok) "cuộn toàn màn hình" else "cuộn thất bại"
                }
                val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                val scrolled = runCatching { el.node!!.performAction(action) }.getOrDefault(false)
                if (scrolled) return "đã cuộn #${el.id} \"${el.label}\""

                // RecyclerView ngang không phản hồi ACTION_SCROLL_* → phải vuốt thật.
                val horizontal = el.width > el.height
                val ok = if (horizontal) {
                    if (forward) svc.swipeFromTo(el.right - 24, el.cy, el.left + 24, el.cy, 280)
                    else svc.swipeFromTo(el.left + 24, el.cy, el.right - 24, el.cy, 280)
                } else {
                    if (forward) svc.swipeFromTo(el.cx, el.bottom - 24, el.cx, el.top + 24, 280)
                    else svc.swipeFromTo(el.cx, el.top + 24, el.cx, el.bottom - 24, 280)
                }
                return if (ok) "vuốt thay cho cuộn #${el.id}" else "cuộn/vuốt #${el.id} thất bại"
            }

            AgentDecision.ACT_BACK -> if (svc.back()) "đã bấm quay lại" else "quay lại thất bại"

            AgentDecision.ACT_HOME -> if (svc.home()) "đã về màn hình chính" else "về nhà thất bại"

            AgentDecision.ACT_WAIT -> {
                val ms = (d.waitMs ?: 1200).coerceIn(200, 15_000)
                delay(ms.toLong())
                "đã chờ ${ms}ms"
            }

            AgentDecision.ACT_LAUNCH -> {
                val pkg = d.pkg?.takeIf { it.contains('.') } ?: DEFAULT_CAPCUT
                val intent = runCatching {
                    context.packageManager.getLaunchIntentForPackage(pkg)
                }.getOrNull()
                if (intent == null) {
                    "không tìm thấy ứng dụng $pkg trên máy"
                } else {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val ok = runCatching { context.startActivity(intent) }.isSuccess
                    if (ok) "đã mở $pkg" else "mở $pkg thất bại"
                }
            }

            else -> "hành động không hỗ trợ: ${d.action}"
        }
    }

    // ────────────────────────────────────────────────────────────────────────
    // KIỂM — chờ màn hình ổn định rồi lấy chữ ký mới
    // ────────────────────────────────────────────────────────────────────────

    private suspend fun settle(
        svc: CapCutAccessibilityService,
        before: String,
        timeoutMs: Long = 2600
    ): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        var current = before
        var changed = false
        while (System.currentTimeMillis() < deadline) {
            delay(180)
            current = runCatching { ScreenReader.capture(svc, 60).signature }.getOrDefault(current)
            if (current != before) {
                changed = true
                break
            }
        }
        if (!changed) return current

        // Chờ giao diện thôi nhấp nháy (animation, load ảnh) để chữ ký không bị nửa vời.
        var stable = current
        var stableCount = 0
        var guard = 0
        while (stableCount < 2 && guard++ < 10) {
            delay(200)
            val s = runCatching { ScreenReader.capture(svc, 60).signature }.getOrDefault(stable)
            if (s == stable) stableCount++ else {
                stableCount = 0
                stable = s
            }
        }
        return stable
    }

    private fun actionKeyOf(d: AgentDecision): String = when (d.action) {
        AgentDecision.ACT_TAP -> "tap:${d.id}"
        AgentDecision.ACT_TAP_XY -> "tap_xy:${d.x},${d.y}"
        AgentDecision.ACT_LONG_PRESS -> "long:${d.x},${d.y}"
        AgentDecision.ACT_SWIPE -> "swipe:${d.x1},${d.y1},${d.x2},${d.y2}"
        AgentDecision.ACT_TYPE -> "type:${d.id}:${d.text?.take(24)}"
        AgentDecision.ACT_SCROLL -> "scroll:${d.id}:${d.direction}"
        else -> d.action
    }

    // ────────────────────────────────────────────────────────────────────────
    // MỞ CAPCUT
    // ────────────────────────────────────────────────────────────────────────

    /**
     * Mở CapCut bằng launch intent. Thử lần lượt các package CapCut đã biết
     * (bản quốc tế, bản Trung, bản OPPO/ColorOS đổi tên) cho tới khi một cái chạy được.
     */
    private fun launchCapCut(): Boolean {
        val pm = context.packageManager
        val candidates = buildList {
            add(DEFAULT_CAPCUT)
            addAll(CapCutAccessibilityService.ALLOWED_PACKAGES)
        }.distinct()
        for (pkg in candidates) {
            val intent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }

    /**
     * Như [launchCapCut] nhưng có đếm số lần thất bại liên tiếp.
     *
     * SỬA 2.0.0 (LỖI M): bản 1.4.x nằm trong vòng `continue` — không mở được CapCut thì
     * mỗi bước lại thử mở, lại thất bại, hết 30 bước rồi trả về "hết bước" mà người dùng
     * không hiểu vì sao. Giờ đếm: 2 lần liền không mở được là kết thúc với lời báo rõ.
     */
    private fun launchCapCutTracked(): Boolean {
        val ok = launchCapCut()
        launchFailedStreak = if (ok) 0 else launchFailedStreak + 1
        return ok
    }

    /** Kết thúc phiên với lời giải thích đúng bệnh: máy chưa có CapCut. */
    private fun capCutMissing(steps: List<AgentStep>, currentPkg: String): AgentOutcome {
        lastStatus = "CapCut chưa được cài trên máy này"
        return AgentOutcome(
            ok = false,
            summary = "Không tìm thấy CapCut trên máy này (đang ở: ${currentPkg.ifBlank { "?" }}). " +
                "Hãy cài CapCut, hoặc dùng tab DIRECTOR — NANG tự dựng video ngay trong app, " +
                "không cần CapCut cũng không cần ffmpeg.",
            steps = steps,
            reason = "capcut_missing"
        )
    }

    // ────────────────────────────────────────────────────────────────────────
    // ẢNH
    // ────────────────────────────────────────────────────────────────────────

    /**
     * Chụp màn hình và (khi cần) **đánh số ô** lên ảnh — Set-of-Mark.
     *
     * SỬA 2.0.0 (LỖI O): bản 1.4.x trả về ảnh trơn, model không biết phần tử #7 nằm ở
     * đâu. Giờ khi cây node nghèo (< 4 phần tử — canvas dòng thời gian CapCut) ta vẽ
     * đúng số hiệu #id của [UiSnapshot] lên ảnh kèm lưới toạ độ thật, nên `{"id":7}`
     * và `{"x":540,"y":1200}` đều trỏ tới một chỗ có thật trên ảnh.
     */
    private suspend fun grabScreenshot(snapshot: UiSnapshot? = null): String? =
        withContext(Dispatchers.IO) {
            val svc = CapCutAccessibilityService.instance ?: return@withContext null
            val file = File(context.cacheDir, "agent_shot.jpg")
            val ok = runCatching { svc.screenshot(file) }.getOrDefault(false)
            if (!ok) return@withContext null
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
            val scaled = scaleDown(bmp, 900)
            var marked = false
            if (snapshot != null && MarkOverlay.shouldMark(snapshot)) {
                marked = runCatching {
                    val (sw, sh) = MarkOverlay.screenSizeOf(snapshot, scaled.width, scaled.height)
                    MarkOverlay.draw(scaled, sw, sh, snapshot.elements)
                    true
                }.getOrDefault(false)
            }
            lastShotMarked = marked
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
            runCatching { file.delete() }
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }

    private fun scaleDown(src: Bitmap, maxWidth: Int): Bitmap {
        if (src.width <= maxWidth) return src
        val ratio = maxWidth.toFloat() / src.width
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, maxWidth, h, true)
    }

    companion object {
        const val DEFAULT_CAPCUT = "com.lemon.lvoverseas"

        /**
         * Ngân sách thời gian cho MỌI lời gọi mạng ở một bước (ms).
         *
         * SỬA 1.4.5: bản 1.4.4 không có trần thời gian. Với readTimeout 90s ×
         * 6 model dự phòng × 3 lần thử, một bước có thể chờ 27 phút. Nhật ký
         * người dùng dừng ngay sau "Bước 1 · nhìn màn hình" — đó là treo mạng,
         * không phải agent không chịu làm gì.
         *
         * 25 giây đủ cho một lần gọi bình thường, và nếu model quá tải thì
         * bộ não cục bộ tiếp quản ngay thay vì bắt người dùng chờ.
         */
        const val NET_BUDGET_MS = 25_000L

        /** Hành động mà nếu màn hình không đổi thì coi như thất bại. */
        private val CHANGE_ACTIONS = setOf(
            AgentDecision.ACT_TAP,
            AgentDecision.ACT_TAP_XY,
            AgentDecision.ACT_LONG_PRESS,
            AgentDecision.ACT_SWIPE,
            AgentDecision.ACT_SCROLL,
            AgentDecision.ACT_BACK,
            AgentDecision.ACT_HOME,
            AgentDecision.ACT_LAUNCH
        )

        val SYSTEM_PROMPT: String = """
Bạn là NANG — tác nhân tự hành điều khiển ứng dụng Android (CapCut) qua Accessibility Service.
Bạn thay người dùng thao tác thật trên màn hình.

NGUYÊN TẮC BẤT DI BẤT DỊCH:
1. Bạn KHÔNG có kịch bản cố định. Mỗi lượt: đọc "MÀN HÌNH HIỆN TẠI" rồi tự quyết định ĐÚNG MỘT hành động.
2. Không giả định màn hình giống lần trước. Chỉ tin vào màn hình được cung cấp ở lượt này.
3. Nếu lịch sử ghi "màn hình KHÔNG đổi", TUYỆT ĐỐI không lặp lại hành động đó. Đổi cách khác.
4. Phần tử trong danh sách có số hiệu #id — bấm bằng id, đừng đoán nhãn.
5. Vùng canvas, dòng thời gian, thước thời gian của CapCut KHÔNG có phần tử trong danh sách.
   Với những vùng đó phải dùng tap_xy / swipe với toạ độ ước lượng từ ảnh và kích thước màn hình.
6. Nếu ứng dụng chưa mở hoặc đang ở app khác, dùng launch.
7. Đừng bấm những nút phá hoại (xoá dự án, đăng công khai, mua bản quyền) trừ khi mục tiêu yêu cầu rõ.
8. Khi mục tiêu đã đạt, trả action "done". Khi chắc chắn không thể đạt, trả "fail" kèm lý do.
9. Nếu phát hiện quy luật giao diện đáng nhớ cho lần sau, thỉnh thoảng dùng action "note".

HÀNH ĐỘNG HỢP LỆ (chọn một):
{"thought":"...","action":"tap","id":12}
{"thought":"...","action":"tap_xy","x":540,"y":1200}
{"thought":"...","action":"long_press","x":540,"y":1200}
{"thought":"...","action":"swipe","x1":540,"y1":1800,"x2":540,"y2":900,"duration":300}
{"thought":"...","action":"type","id":7,"text":"nội dung"}
{"thought":"...","action":"scroll","id":9,"direction":"down"}
{"thought":"...","action":"back"}
{"thought":"...","action":"home"}
{"thought":"...","action":"wait","wait_ms":1500}
{"thought":"...","action":"launch","package":"com.lemon.lvoverseas"}
{"thought":"...","action":"note","note":"bài học"}
{"thought":"...","action":"done","summary":"đã làm gì"}
{"thought":"...","action":"fail","reason":"vì sao"}

QUY TẮC ĐẦU RA:
- Chỉ trả về MỘT object JSON. Không markdown, không giải thích ngoài JSON.
- "thought" viết bằng tiếng Việt, ngắn gọn, nói rõ bạn nhìn thấy gì và vì sao chọn hành động này.
- Mỗi lượt chỉ một hành động. Không gộp nhiều hành động.
""".trimIndent()
    }
}
