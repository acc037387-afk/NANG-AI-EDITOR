package vn.nang.aieditor.ai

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
            model = "gemini-2.0-flash",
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
class HttpAiProvider(val config: ProviderConfig) {

    suspend fun complete(
        messages: List<AiMessage>,
        system: String? = null,
        jsonMode: Boolean = false,
        maxTokens: Int = 2048,
        temperature: Double = 0.4
    ): String {
        val (url, body, headers) = when (config.style) {
            ApiStyle.OPENAI -> openAiRequest(messages, system, jsonMode, maxTokens, temperature, null)
            ApiStyle.GEMINI -> geminiRequest(messages, system, jsonMode, maxTokens, temperature, null)
            ApiStyle.CLAUDE -> claudeRequest(messages, system, maxTokens, temperature, null)
        }
        val raw = post(url, body.toString(), headers)
        return parse(raw)
    }

    suspend fun vision(prompt: String, jpegBase64: String, system: String? = null): String {
        require(config.vision) { "${config.label} không hỗ trợ ảnh" }
        val (url, body, headers) = when (config.style) {
            ApiStyle.OPENAI -> openAiRequest(
                listOf(AiMessage("user", prompt)), system, false, 1024, 0.2, jpegBase64
            )
            ApiStyle.GEMINI -> geminiRequest(
                listOf(AiMessage("user", prompt)), system, false, 1024, 0.2, jpegBase64
            )
            ApiStyle.CLAUDE -> claudeRequest(
                listOf(AiMessage("user", prompt)), system, 1024, 0.2, jpegBase64
            )
        }
        return parse(post(url, body.toString(), headers))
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
        return Triple(config.baseUrl, body, headers)
    }

    private fun geminiRequest(
        messages: List<AiMessage>, system: String?, jsonMode: Boolean,
        maxTokens: Int, temperature: Double, image: String?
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
        val url = "$base/models/${config.model}:generateContent?key=${config.apiKey}"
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
        return when (config.style) {
            ApiStyle.OPENAI -> json.optJSONArray("choices")
                ?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            ApiStyle.GEMINI -> json.optJSONArray("candidates")
                ?.optJSONObject(0)?.optJSONObject("content")
                ?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
            ApiStyle.CLAUDE -> json.optJSONArray("content")
                ?.optJSONObject(0)?.optString("text").orEmpty()
        }.ifBlank { throw AiException("Phản hồi rỗng từ ${config.label}") }
    }

    private fun post(url: String, body: String, headers: Map<String, String>): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TimeUnit.SECONDS.toMillis(20).toInt()
                readTimeout = TimeUnit.SECONDS.toMillis(90).toInt()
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
                throw AiException("${config.label} HTTP $code: ${text.take(400)}", code)
            }
            return text
        } finally {
            conn?.disconnect()
        }
    }
}
