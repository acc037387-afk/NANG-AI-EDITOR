package vn.nang.aieditor.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class TranscriptSegment(val startMs: Long, val endMs: Long, val text: String)

data class Transcript(val text: String, val language: String, val segments: List<TranscriptSegment>)

/**
 * Nhận dạng giọng nói qua Whisper (OpenAI hoặc endpoint tương thích như Groq/faster-whisper).
 * Gửi file audio dạng multipart, nhận verbose_json để lấy mốc thời gian cho phụ đề.
 */
class WhisperClient(
    private val endpointProvider: () -> String,
    private val keyProvider: () -> String,
    private val modelProvider: () -> String
) {

    fun configured(): Boolean = keyProvider().isNotBlank()

    fun transcribe(audioFile: File, language: String? = null): Transcript {
        val key = keyProvider()
        if (key.isBlank()) throw AiException("Chưa có Whisper API key (AI Manager → Whisper)")
        val endpoint = endpointProvider().ifBlank { "https://api.openai.com/v1/audio/transcriptions" }
        val boundary = "----NangBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 180_000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            DataOutputStream(conn.outputStream).use { out ->
                fun field(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes("\r\n")
                }
                field("model", modelProvider().ifBlank { "whisper-1" })
                field("response_format", "verbose_json")
                field("timestamp_granularities[]", "segment")
                if (!language.isNullOrBlank()) field("language", language)

                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"audio.m4a\"\r\n")
                out.writeBytes("Content-Type: audio/m4a\r\n\r\n")
                FileInputStream(audioFile).use { it.copyTo(out) }
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw AiException("Whisper HTTP $code: ${body.take(300)}", code)
            val json = JSONObject(body)
            val segmentsJson = json.optJSONArray("segments")
            val segments = if (segmentsJson == null) emptyList() else (0 until segmentsJson.length()).mapNotNull { i ->
                val o = segmentsJson.optJSONObject(i) ?: return@mapNotNull null
                TranscriptSegment(
                    startMs = (o.optDouble("start", 0.0) * 1000).toLong(),
                    endMs = (o.optDouble("end", 0.0) * 1000).toLong(),
                    text = o.optString("text", "").trim()
                )
            }
            return Transcript(
                text = json.optString("text", segments.joinToString(" ") { it.text }),
                language = json.optString("language", language ?: "vi"),
                segments = segments
            )
        } finally {
            conn.disconnect()
        }
    }
}
