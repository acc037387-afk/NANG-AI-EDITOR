package vn.nang.aieditor.ai

import java.util.concurrent.ConcurrentHashMap

/**
 * Chọn nhà cung cấp phù hợp nhất cho từng loại việc và tự chuyển sang phương án dự phòng
 * khi provider chính lỗi (hết hạn mức, sai khoá, mất mạng...).
 */
class AiRouter(private val providerSource: () -> List<ProviderConfig>) {

    private val failures = ConcurrentHashMap<String, Failure>()

    private data class Failure(val count: Int, val at: Long, val message: String)

    fun available(): List<ProviderConfig> = providerSource().filter { it.enabled && it.ready }

    fun status(id: String): String? {
        val f = failures[id] ?: return null
        if (System.currentTimeMillis() - f.at > COOLDOWN_MS) {
            failures.remove(id)
            return null
        }
        return f.message
    }

    fun candidates(capability: String): List<ProviderConfig> {
        val all = available()
        val matching = all.filter { capability in it.capabilities }
        val rest = all.filter { capability !in it.capabilities }
        val ordered = (matching + rest).sortedByDescending { score(it, capability) }
        return ordered.filter { status(it.id) == null }.ifEmpty { ordered }
    }

    private fun score(p: ProviderConfig, capability: String): Int {
        var s = 0
        if (capability in p.capabilities) s += 100
        if (capability == Capabilities.VISION && p.vision) s += 40
        if (capability == Capabilities.PLAN && Capabilities.CODE in p.capabilities) s += 10
        if (capability == Capabilities.FAST && Capabilities.CHEAP in p.capabilities) s += 10
        s -= failures[p.id]?.count ?: 0
        return s
    }

    suspend fun <T> withFallback(
        capability: String,
        block: suspend (HttpAiProvider) -> T
    ): Pair<ProviderConfig, T> {
        val list = candidates(capability)
        if (list.isEmpty()) {
            throw AiException("Chưa có API key. Mở tab AI Manager để thêm khoá cho OpenAI, Gemini, Claude, DeepSeek hoặc Grok.")
        }
        var last: Exception? = null
        for (config in list) {
            try {
                val result = block(HttpAiProvider(config))
                failures.remove(config.id)
                return config to result
            } catch (e: Exception) {
                last = e
                val prev = failures[config.id]?.count ?: 0
                failures[config.id] = Failure(prev + 1, System.currentTimeMillis(), e.message ?: "lỗi")
            }
        }
        throw last ?: AiException("Tất cả nhà cung cấp đều thất bại")
    }

    suspend fun ask(
        capability: String,
        messages: List<AiMessage>,
        system: String? = null,
        jsonMode: Boolean = false
    ): String = withFallback(capability) { it.complete(messages, system, jsonMode) }.second

    suspend fun see(capability: String, prompt: String, jpegBase64: String): String =
        withFallback(capability) { it.vision(prompt, jpegBase64) }.second

    companion object {
        private const val COOLDOWN_MS = 90_000L
    }
}
