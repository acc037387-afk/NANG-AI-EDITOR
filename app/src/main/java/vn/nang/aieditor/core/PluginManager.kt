package vn.nang.aieditor.core

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import vn.nang.aieditor.ai.ApiStyle
import vn.nang.aieditor.ai.Capabilities
import vn.nang.aieditor.ai.ProviderConfig
import java.io.File

data class ToolPlugin(
    val id: String,
    val label: String,
    val binary: File?,
    val note: String
) {
    val installed: Boolean get() = binary?.exists() == true && binary.canExecute()
}

/**
 * Plugin = file JSON trong filesDir/plugins.
 * - type "provider": thêm nhà cung cấp AI tương thích OpenAI (self-host, proxy, Ollama...).
 * - type "tool": công cụ nhị phân như ffmpeg (đặt ở filesDir/bin).
 */
class PluginManager(private val context: Context) {

    private val dir = File(context.filesDir, "plugins").apply { mkdirs() }
    private val binDir = File(context.filesDir, "bin").apply { mkdirs() }

    fun binDirectory(): File = binDir

    fun manifests(): List<JSONObject> = (dir.listFiles { f -> f.extension == "json" } ?: emptyArray())
        .mapNotNull { runCatching { JSONObject(it.readText()) }.getOrNull() }

    fun providers(): List<ProviderConfig> = manifests().mapNotNull { json ->
        if (json.optString("type") != "provider") return@mapNotNull null
        val id = json.optString("id").ifBlank { return@mapNotNull null }
        val caps = json.optJSONArray("capabilities")
        val capabilities = if (caps == null) setOf(Capabilities.CHAT) else
            (0 until caps.length()).map { caps.optString(it) }.filter { it.isNotBlank() }.toSet()
        ProviderConfig(
            id = "plugin:$id",
            label = json.optString("label", id),
            style = when (json.optString("style", "openai").lowercase()) {
                "gemini" -> ApiStyle.GEMINI
                "claude", "anthropic" -> ApiStyle.CLAUDE
                else -> ApiStyle.OPENAI
            },
            baseUrl = json.optString("baseUrl"),
            model = json.optString("model"),
            apiKey = json.optString("apiKey"),
            vision = json.optBoolean("vision", false),
            capabilities = capabilities,
            enabled = json.optBoolean("enabled", true),
            fromPlugin = true
        )
    }

    fun tools(): List<ToolPlugin> = manifests().mapNotNull { json ->
        if (json.optString("type") != "tool") return@mapNotNull null
        val id = json.optString("id").ifBlank { return@mapNotNull null }
        val binaryName = json.optString("binary", id)
        ToolPlugin(
            id = id,
            label = json.optString("label", id),
            binary = File(binDir, binaryName),
            note = json.optString("note", "")
        )
    }

    fun installProvider(json: String): Result<ProviderConfig> = runCatching {
        val obj = JSONObject(json)
        require(obj.optString("id").isNotBlank()) { "Thiếu \"id\"" }
        require(obj.optString("baseUrl").isNotBlank()) { "Thiếu \"baseUrl\"" }
        require(obj.optString("model").isNotBlank()) { "Thiếu \"model\"" }
        if (!obj.has("type")) obj.put("type", "provider")
        if (!obj.has("capabilities")) obj.put("capabilities", JSONArray().put(Capabilities.CHAT))
        File(dir, "provider_${obj.optString("id")}.json").writeText(obj.toString(2))
        providers().first { it.id == "plugin:" + obj.optString("id") }
    }

    fun remove(pluginId: String) {
        dir.listFiles()?.forEach { f ->
            val json = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return@forEach
            if (json.optString("id") == pluginId) f.delete()
        }
    }

    /** Cài ffmpeg: người dùng chọn file binary arm64 đã tải sẵn. */
    fun installBinary(uri: Uri, name: String = "ffmpeg"): Result<File> = runCatching {
        val target = File(binDir, name)
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { input.copyTo(it) }
        } ?: error("Không đọc được file đã chọn")
        target.setExecutable(true)
        File(dir, "tool_ffmpeg.json").writeText(
            JSONObject()
                .put("type", "tool")
                .put("id", "ffmpeg")
                .put("label", "FFmpeg")
                .put("binary", name)
                .put("note", "Dùng cho burn phụ đề, hiệu ứng màu và scale 1080p.")
                .toString(2)
        )
        target
    }
}
