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
}
