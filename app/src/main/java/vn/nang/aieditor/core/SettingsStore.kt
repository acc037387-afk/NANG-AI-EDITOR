package vn.nang.aieditor.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import vn.nang.aieditor.ai.BuiltinProviders
import vn.nang.aieditor.ai.ProviderConfig

/**
 * Lưu API key trong EncryptedSharedPreferences (AES256-GCM, khoá nằm trong Android Keystore).
 * Nếu thiết bị không hỗ trợ, tự hạ cấp xuống prefs thường và ghi cảnh báo để UI hiển thị.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences
    var encryptionAvailable: Boolean = true
        private set

    init {
        val secure = runCatching {
            val key = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "nang_secure_prefs",
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            ) as SharedPreferences
        }
        if (secure.isSuccess) {
            prefs = secure.getOrThrow()
        } else {
            encryptionAvailable = false
            prefs = context.getSharedPreferences("nang_prefs_plain", Context.MODE_PRIVATE)
        }
    }

    fun key(providerId: String): String = prefs.getString("key_$providerId", "").orEmpty()
    fun model(providerId: String): String =
        prefs.getString("model_$providerId", "").orEmpty()
            .ifBlank { BuiltinProviders.all.firstOrNull { it.id == providerId }?.model.orEmpty() }
    fun endpoint(providerId: String): String =
        prefs.getString("endpoint_$providerId", "").orEmpty()
            .ifBlank { BuiltinProviders.all.firstOrNull { it.id == providerId }?.baseUrl.orEmpty() }
    fun enabled(providerId: String): Boolean = prefs.getBoolean("enabled_$providerId", true)

    fun saveProvider(id: String, apiKey: String, model: String, endpoint: String, enabled: Boolean) {
        prefs.edit()
            .putString("key_$id", apiKey.trim())
            .putString("model_$id", model.trim())
            .putString("endpoint_$id", endpoint.trim())
            .putBoolean("enabled_$id", enabled)
            .apply()
    }

    fun configuredProviders(): List<ProviderConfig> = BuiltinProviders.all.map { base ->
        base.copy(
            apiKey = key(base.id),
            model = model(base.id),
            baseUrl = endpoint(base.id),
            enabled = enabled(base.id)
        )
    }

    var whisperEndpoint: String
        get() = prefs.getString("whisper_endpoint", "https://api.openai.com/v1/audio/transcriptions").orEmpty()
        set(v) { prefs.edit().putString("whisper_endpoint", v.trim()).apply() }

    var whisperKey: String
        get() = prefs.getString("whisper_key", "").orEmpty()
        set(v) { prefs.edit().putString("whisper_key", v.trim()).apply() }

    var whisperModel: String
        get() = prefs.getString("whisper_model", "whisper-1").orEmpty()
        set(v) { prefs.edit().putString("whisper_model", v.trim()).apply() }

    var defaultAspect: String
        get() = prefs.getString("default_aspect", "9:16").orEmpty()
        set(v) { prefs.edit().putString("default_aspect", v).apply() }

    var defaultResolution: String
        get() = prefs.getString("default_resolution", "1080p").orEmpty()
        set(v) { prefs.edit().putString("default_resolution", v).apply() }

    var capcutPackage: String
        get() = prefs.getString("capcut_package", "com.lemon.lvoverseas").orEmpty()
        set(v) { prefs.edit().putString("capcut_package", v.trim()).apply() }

    var requireConfirmation: Boolean
        get() = prefs.getBoolean("require_confirm", true)
        set(v) { prefs.edit().putBoolean("require_confirm", v).apply() }

    // ─────────────────────────────────────────────────────────────────────
    // XUẤT / NHẬP CẤU HÌNH
    //
    // Vì sao cần: từ 1.2.7 lên 1.3.1 buộc phải GỠ bản cũ một lần (chữ ký APK
    // khác nhau — lỗi "Không cài đè lên được"). Gỡ app là mất toàn bộ API key
    // đã nhập. Hai hàm này cho phép copy cấu hình ra ngoài trước khi gỡ, rồi
    // dán lại sau khi cài bản mới.
    //
    // Định dạng: JSON phẳng, KHÔNG mã hoá — người dùng tự chịu trách nhiệm
    // nơi lưu. Chỉ chứa những gì cần để dựng lại, không chứa log hay media.
    // ─────────────────────────────────────────────────────────────────────

    fun exportJson(): String {
        val root = org.json.JSONObject()
        root.put("app", "NANG AI EDITOR")
        root.put("schema", 1)
        root.put("exportedAt", System.currentTimeMillis())

        val providersArr = org.json.JSONArray()
        BuiltinProviders.all.forEach { base ->
            val o = org.json.JSONObject()
            o.put("id", base.id)
            o.put("key", key(base.id))
            o.put("model", model(base.id))
            o.put("endpoint", endpoint(base.id))
            o.put("enabled", enabled(base.id))
            providersArr.put(o)
        }
        root.put("providers", providersArr)

        root.put("whisperEndpoint", whisperEndpoint)
        root.put("whisperKey", whisperKey)
        root.put("whisperModel", whisperModel)
        root.put("defaultAspect", defaultAspect)
        root.put("defaultResolution", defaultResolution)
        root.put("capcutPackage", capcutPackage)
        root.put("requireConfirmation", requireConfirmation)
        return root.toString(2)
    }

    /** Trả về số mục đã áp dụng. Ném lỗi nếu JSON không hợp lệ. */
    fun importJson(json: String): Int {
        val root = org.json.JSONObject(json)
        if (root.optString("app") != "NANG AI EDITOR") {
            throw IllegalArgumentException("Không phải tệp cấu hình NANG AI EDITOR")
        }
        var applied = 0

        root.optJSONArray("providers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                saveProvider(
                    id = id,
                    apiKey = o.optString("key"),
                    model = o.optString("model"),
                    endpoint = o.optString("endpoint"),
                    enabled = o.optBoolean("enabled", true)
                )
                applied++
            }
        }

        if (root.has("whisperEndpoint")) whisperEndpoint = root.optString("whisperEndpoint")
        if (root.has("whisperKey")) whisperKey = root.optString("whisperKey")
        if (root.has("whisperModel")) whisperModel = root.optString("whisperModel")
        if (root.has("defaultAspect")) defaultAspect = root.optString("defaultAspect")
        if (root.has("defaultResolution")) defaultResolution = root.optString("defaultResolution")
        if (root.has("capcutPackage")) capcutPackage = root.optString("capcutPackage")
        if (root.has("requireConfirmation")) requireConfirmation = root.optBoolean("requireConfirmation")
        return applied
    }
}
