package vn.nang.aieditor.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

enum class ApiStyle { OPENAI, GEMINI, CLAUDE }

data class AiMessage(val role: String, val content: String)

data class ProviderConfig(
    val id: String,
    val label: String,
    val style: ApiStyle,
    val baseUrl: String,
    val model: String,
    val apiKey: String = "",
    val vision: Boolean = false,
    val capabilities: Set<String> = setOf(Capabilities.CHAT),
    val enabled: Boolean = true,
    val fromPlugin: Boolean = false
) {
    val ready: Boolean get() = apiKey.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank()
    fun withKey(key: String) = copy(apiKey = key)
}

object Capabilities {
    const val CHAT = "chat"
    const val PLAN = "plan"
    const val VISION = "vision"
    const val CODE = "code"
    const val FAST = "fast"
    const val CHEAP = "cheap"
}

object BuiltinProviders {
    val all: List<ProviderConfig> = listOf(
        ProviderConfig(
            id = "openai",
            label = "OpenAI",
            style = ApiStyle.OPENAI,
            baseUrl = "https://api.openai.com/v1/chat/completions",
            model = "gpt-4o-mini",
            vision = true,
            capabilities = setOf(Capabilities.CHAT, Capabilities.PLAN, Capabilities.VISION, Capabilities.CODE)
        ),
        ProviderConfig(
            id = "gemini",
            label = "Gemini",
            style = ApiStyle.GEMINI,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            model = "gemini-3.5-flash",
            vision = true,
            capabilities = setOf(Capabilities.CHAT, Capabilities.PLAN, Capabilities.VISION, Capabilities.FAST, Capabilities.CHEAP)
        ),
        ProviderConfig(
            id = "claude",
            label = "Claude",
            style = ApiStyle.CLAUDE,
            baseUrl = "https://api.anthropic.com/v1/messages",
            model = "claude-3-5-sonnet-latest",
            vision = true,
            capabilities = setOf(Capabilities.CHAT, Capabilities.PLAN, Capabilities.CODE)
        ),
        ProviderConfig(
            id = "deepseek",
            label = "DeepSeek",
            style = ApiStyle.OPENAI,
            baseUrl = "https://api.deepseek.com/v1/chat/completions",
            model = "deepseek-chat",
            capabilities = setOf(Capabilities.CHAT, Capabilities.CODE, Capabilities.CHEAP)
        ),
        ProviderConfig(
            id = "grok",
            label = "Grok (xAI)",
            style = ApiStyle.OPENAI,
            baseUrl = "https://api.x.ai/v1/chat/completions",
            model = "grok-2-latest",
            capabilities = setOf(Capabilities.CHAT, Capabilities.PLAN)
        )
    )
}

class AiException(message: String, val status: Int = 0) : Exception(message)

/**
 * One HTTP implementation that speaks all three wire formats we support:
 * OpenAI chat-completions, Google generateContent and Anthropic messages.
 * Plugin providers reuse the OpenAI format with a different base URL.
 */
/** Các model Gemini còn hoạt động, xếp theo mức ưu tiên. */
private val GEMINI_MODEL_FALLBACKS = listOf(
    "gemini-3.5-flash",
    "gemini-3.5-flash-lite",
    "gemini-flash-latest",
    "gemini-3-flash",
    "gemini-3.8-flash",
    "gemini-3.5-pro"
)

class HttpAiProvider(val config: ProviderConfig) {

    suspend fun complete(
        messages: List<AiMessage>,
        system: String? = null,
        jsonMode: Boolean = false,
        maxTokens: Int = 2048,
        temperature: Double = 0.4
    ): String {
        return sendWithFallback { model ->
            when (config.style) {
                ApiStyle.OPENAI -> openAiRequest(messages, system, jsonMode, maxTokens, temperature, null)
                ApiStyle.GEMINI -> geminiRequest(messages, system, jsonMode, maxTokens, temperature, null, model)
                ApiStyle.CLAUDE -> claudeRequest(messages, system, maxTokens, temperature, null)
            }
        }
    }

    suspend fun vision(prompt: String, jpegBase64: String, system: String? = null): String {
        require(config.vision) { "${config.label} không hỗ trợ ảnh" }
        return sendWithFallback { model ->
            when (config.style) {
                ApiStyle.OPENAI -> openAiRequest(
                    listOf(AiMessage("user", prompt)), system, false, 1024, 0.2, jpegBase64
                )
                ApiStyle.GEMINI -> geminiRequest(
                    listOf(AiMessage("user", prompt)), system, false, 1024, 0.2, jpegBase64, model
                )
                ApiStyle.CLAUDE -> claudeRequest(
                    listOf(AiMessage("user", prompt)), system, 1024, 0.2, jpegBase64
                )
            }
        }
    }

    /**
     * Google khai tử model khá nhanh: `gemini-2.0-flash` / `gemini-2.5-flash` giờ
     * trả 404 "no longer available to new users" với key mới. Khi gặp 404/400 với
     * style GEMINI, tự thử lần lượt các model còn sống thay vì báo lỗi cho người dùng.
     */
    private suspend fun sendWithFallback(
        build: (String) -> Triple<String, JSONObject, Map<String, String>>
    ): String {
        val chain = if (config.style == ApiStyle.GEMINI) {
            (listOf(config.model) + GEMINI_MODEL_FALLBACKS).distinct()
        } else {
            listOf(config.model)
        }
        var last: AiException? = null
        for (model in chain) {
            val (url, body, headers) = build(model)
            try {
                val raw = withContext(Dispatchers.IO) { post(url, body.toString(), headers) }
                return parse(raw)
            } catch (e: AiException) {
                last = e
                // 400/404: model đã bị khai tử → đổi model.
                // 429/500/502/503/504: model đang quá tải → đổi model NGAY, không chờ.
                //   Log 1.4.3 cho thấy `gemini-3.5-flash` trả 503 "high demand" ở MỌI
                //   bước, mà bản cũ chỉ đổi model khi 400/404, nên agent rơi hết vào
                //   bộ não cục bộ. Giờ 503 cũng đổi model, và nếu model khác trả lời
                //   được thì agent có trí tuệ thật thay vì đoán theo nhãn.
                val retryable = config.style == ApiStyle.GEMINI &&
                    e.status in setOf(400, 404, 429, 500, 502, 503, 504)
                if (!retryable) throw e
            }
        }
        throw last ?: AiException("Không gọi được ${config.label}")
    }

    private fun openAiRequest(
        messages: List<AiMessage>, system: String?, jsonMode: Boolean,
        maxTokens: Int, temperature: Double, image: String?
    ): Triple<String, JSONObject, Map<String, String>> {
        val arr = JSONArray()
        if (system != null) arr.put(JSONObject().put("role", "system").put("content", system))
        messages.forEachIndexed { index, m ->
            val isLastUser = image != null && index == messages.lastIndex && m.role == "user"
            if (isLastUser) {
                val parts = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", m.content))
                    .put(
                        JSONObject().put("type", "image_url").put(
                            "image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,$image")
                        )
                    )
                arr.put(JSONObject().put("role", "user").put("content", parts))
            } else {
                arr.put(JSONObject().put("role", m.role).put("content", m.content))
            }
        }
        val body = JSONObject()
            .put("model", config.model)
            .put("messages", arr)
            .put("max_tokens", maxTokens)
            .put("temperature", temperature)
        if (jsonMode) body.put("response_format", JSONObject().put("type", "json_object"))
        val headers = mapOf("Authorization" to "Bearer ${config.apiKey}")
        return Triple(normalizeOpenAiUrl(config.baseUrl), body, headers)
    }

    private fun geminiRequest(
        messages: List<AiMessage>, system: String?, jsonMode: Boolean,
        maxTokens: Int, temperature: Double, image: String?,
        model: String = config.model
    ): Triple<String, JSONObject, Map<String, String>> {
        val contents = JSONArray()
        messages.forEachIndexed { index, m ->
            val parts = JSONArray()
            val isLastUser = image != null && index == messages.lastIndex
            if (isLastUser) {
                parts.put(JSONObject().put("text", m.content))
                parts.put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject().put("mime_type", "image/jpeg").put("data", image)
                    )
                )
            } else {
                parts.put(JSONObject().put("text", m.content))
            }
            contents.put(
                JSONObject()
                    .put("role", if (m.role == "assistant") "model" else "user")
                    .put("parts", parts)
            )
        }
        val body = JSONObject()
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", temperature).put("maxOutputTokens", maxTokens))
        if (system != null) {
            body.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
        }
        if (jsonMode) {
            body.getJSONObject("generationConfig").put("responseMimeType", "application/json")
        }
        val base = config.baseUrl.trimEnd('/')
        val url = "$base/models/$model:generateContent?key=${config.apiKey}"
        return Triple(url, body, emptyMap())
    }

    private fun claudeRequest(
        messages: List<AiMessage>, system: String?,
        maxTokens: Int, temperature: Double, image: String?
    ): Triple<String, JSONObject, Map<String, String>> {
        val arr = JSONArray()
        messages.forEachIndexed { index, m ->
            val isLastUser = image != null && index == messages.lastIndex
            if (isLastUser) {
                val content = JSONArray()
                    .put(
                        JSONObject().put("type", "image").put(
                            "source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", "image/jpeg")
                                .put("data", image)
                        )
                    )
                    .put(JSONObject().put("type", "text").put("text", m.content))
                arr.put(JSONObject().put("role", "user").put("content", content))
            } else {
                arr.put(JSONObject().put("role", m.role).put("content", m.content))
            }
        }
        val body = JSONObject()
            .put("model", config.model)
            .put("max_tokens", maxTokens)
            .put("temperature", temperature)
            .put("messages", arr)
        if (system != null) body.put("system", system)
        val headers = mapOf(
            "x-api-key" to config.apiKey,
            "anthropic-version" to "2023-06-01"
        )
        return Triple(config.baseUrl, body, headers)
    }

    private fun parse(raw: String): String {
        val json = JSONObject(raw)
        val text = when (config.style) {
            ApiStyle.OPENAI -> {
                val message = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                message?.optString("content").orEmpty()
                    .ifBlank { message?.optString("reasoning_content").orEmpty() }
            }
            ApiStyle.GEMINI -> {
                // Gemini có thể trả nhiều part, part đầu có thể là "thought" → phải nối các part text.
                val parts = json.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                buildString {
                    if (parts != null) for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        if (part.optBoolean("thought", false)) continue
                        val t = part.optString("text")
                        if (t.isNotBlank()) append(t)
                    }
                }
            }
            ApiStyle.CLAUDE -> {
                val blocks = json.optJSONArray("content")
                buildString {
                    if (blocks != null) for (i in 0 until blocks.length()) {
                        val block = blocks.optJSONObject(i) ?: continue
                        if (block.optString("type") == "text") append(block.optString("text"))
                    }
                }
            }
        }
        if (text.isBlank()) {
            val reason = when (config.style) {
                ApiStyle.OPENAI -> json.optJSONArray("choices")?.optJSONObject(0)?.optString("finish_reason").orEmpty()
                ApiStyle.GEMINI -> json.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason").orEmpty()
                ApiStyle.CLAUDE -> json.optString("stop_reason")
            }
            val hint = when {
                reason.equals("length", true) || reason.equals("max_tokens", true) || reason.equals("MAX_TOKENS", true) ->
                    " (bị cắt vì hết max_tokens – thử yêu cầu ngắn hơn)"
                reason.isNotBlank() -> " (finish: $reason)"
                else -> ""
            }
            throw AiException("Phản hồi rỗng từ ${config.label}$hint")
        }
        return text
    }

    /**
     * Người dùng hay nhập endpoint thiếu phần đường dẫn (vd "https://api.openai.com"),
     * khiến request rơi vào trang chủ và trả 404. Tự bổ sung cho đúng.
     */
    private fun normalizeOpenAiUrl(raw: String): String {
        var url = raw.trim().trimEnd('/')
        if (url.isEmpty()) return url
        val lower = url.lowercase()
        if (lower.endsWith("/chat/completions") || lower.endsWith("/completions")) return url
        if (lower.endsWith("/v1")) return "$url/chat/completions"
        if (lower.endsWith(".com") || lower.endsWith(".ai") || lower.endsWith(".io") ||
            lower.endsWith(".org") || lower.endsWith(".net")
        ) return "$url/v1/chat/completions"
        return "$url/chat/completions"
    }

    private fun friendlyError(code: Int, text: String): String {
        val hint = when (code) {
            401, 403 -> "API key sai hoặc không có quyền. Kiểm tra lại key trong tab AI."
            404 -> if (config.style == ApiStyle.GEMINI)
                "Model không còn được Google cấp cho key mới (thường là gemini-2.0-flash / gemini-2.5-flash). " +
                    "Đổi Model sang gemini-3.5-flash hoặc gemini-3.5-flash-lite."
            else "Sai endpoint hoặc sai tên model. Kiểm tra ô Endpoint và Model."
            429 -> "Hết quota / bị giới hạn tốc độ. Thử provider khác hoặc chờ vài phút."
            in 500..599 -> "Máy chủ của provider đang lỗi. Thử lại sau hoặc đổi provider."
            else -> ""
        }
        val detail = text.take(300)
        return "${config.label} HTTP $code: $hint\n$detail".trim()
    }

    private fun post(url: String, body: String, headers: Map<String, String>): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                // ── SỬA 1.4.5 ────────────────────────────────────────────────
                // Bản 1.4.4 để readTimeout = 90s. Cộng với việc `sendWithFallback`
                // thử 6 model và `decide()` lặp 3 lần, một bước có thể treo tới
                // 6 × 90s × 3 = 27 PHÚT trên mạng. Nhật ký 1.4.4 của người dùng
                // dừng ngay sau dòng "Bước 1 · nhìn màn hình" — đó chính là hiện
                // tượng treo này, không phải agent "không làm gì".
                // Giờ: 8s kết nối, 22s đọc. Quá 22s thì bỏ và chuyển model khác.
                connectTimeout = TimeUnit.SECONDS.toMillis(8).toInt()
                readTimeout = TimeUnit.SECONDS.toMillis(22).toInt()
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            if (code !in 200..299) {
                throw AiException(friendlyError(code, text), code)
            }
            return text
        } catch (e: AiException) {
            throw e
        } catch (e: Exception) {
            throw AiException(
                "Không kết nối được ${config.label} (${e.javaClass.simpleName}: ${e.message}). " +
                    "Kiểm tra mạng / endpoint: $url",
                0
            )
        } finally {
            conn?.disconnect()
        }
    }
}
