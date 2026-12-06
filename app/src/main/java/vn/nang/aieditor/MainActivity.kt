package vn.nang.aieditor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.json.JSONArray

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NANGApp() }
    }
}

@Composable
private fun NANGApp() {
    var tab by remember { mutableStateOf("Chat") }
    var provider by remember { mutableStateOf("OpenAI-compatible") }
    var endpoint by remember { mutableStateOf("https://api.openai.com/v1/chat/completions") }
    var model by remember { mutableStateOf("gpt-4o-mini") }
    var key by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val log = remember { mutableStateListOf("NANG AI: Ứng dụng đã khởi động. Thêm API ở AI Manager để trò chuyện.") }
    val scope = rememberCoroutineScope()
    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF8A32), background = Color(0xFF101114), surface = Color(0xFF1C1E24))) {
        Column(Modifier.fillMaxSize().background(Color(0xFF101114)).padding(16.dp)) {
            Text("NANG AI EDITOR", color = Color(0xFFFF8A32), fontSize = 25.sp)
            Text("ANDROID • MULTI-AI VIDEO WORKFLOW", color = Color.LightGray, fontSize = 11.sp)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Chat", "AI Manager", "Video Studio", "CapCut Agent").forEach {
                    FilterChip(selected = tab == it, onClick = { tab = it }, label = { Text(it) })
                }
            }
            Spacer(Modifier.height(12.dp))
            when (tab) {
                "AI Manager" -> {
                    Text("CẤU HÌNH NHÀ CUNG CẤP", color = Color.White)
                    listOf("OpenAI-compatible", "Gemini").forEach { p ->
                        FilterChip(selected = provider == p, onClick = {
                            provider = p
                            if (p == "Gemini") { endpoint = "https://generativelanguage.googleapis.com/v1beta/models"; model = "gemini-2.0-flash" }
                            else { endpoint = "https://api.openai.com/v1/chat/completions"; model = "gpt-4o-mini" }
                        }, label = { Text(p) })
                    }
                    Input("API key", key, { key = it })
                    Input("Model", model, { model = it })
                    Input("Endpoint", endpoint, { endpoint = it })
                    Text("API key chỉ lưu trong bộ nhớ phiên bản MVP này; không chia sẻ APK chứa khóa.", color = Color(0xFFFFB36B), fontSize = 12.sp)
                }
                "Video Studio" -> {
                    Text("VIDEO STUDIO", color = Color.White, fontSize = 19.sp)
                    Text("Khu vực chuẩn bị cho chọn media, cắt ghép, phụ đề và xuất video. Chức năng render chưa được tích hợp trong bản build khởi tạo.", color = Color.LightGray)
                }
                "CapCut Agent" -> {
                    Text("CAPCUT AGENT", color = Color.White, fontSize = 19.sp)
                    Text("Bản khởi tạo chưa điều khiển CapCut. Tự động hóa giao diện cần AccessibilityService riêng, kiểm thử theo phiên bản CapCut và xác nhận thao tác từ người dùng.", color = Color(0xFFFFB36B))
                }
                else -> {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(log) { Text(it, color = Color.White, modifier = Modifier.fillMaxWidth().background(Color(0xFF20232A), RoundedCornerShape(10.dp)).padding(12.dp)) }
                    }
                    Input("Nhập yêu cầu dựng video...", prompt, { prompt = it })
                    Button(enabled = !busy && prompt.isNotBlank(), onClick = {
                        val q = prompt.trim(); prompt = ""; log.add("Bạn: $q")
                        if (key.isBlank()) log.add("NANG AI: Hãy nhập API key trong AI Manager.")
                        else {
                            busy = true
                            scope.launch {
                                val answer = runCatching { callProvider(provider, endpoint, model, key, q) }.getOrElse { "Lỗi API: ${it.message}" }
                                log.add("AI: $answer"); busy = false
                            }
                        }
                    }) { Text(if (busy) "Đang xử lý..." else "Gửi yêu cầu") }
                }
            }
        }
    }
}

@Composable
private fun Input(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, color = Color.LightGray, fontSize = 12.sp)
        BasicTextField(value, onChange, Modifier.fillMaxWidth().background(Color(0xFF252830), RoundedCornerShape(8.dp)).padding(12.dp), textStyle = androidx.compose.ui.text.TextStyle(color = Color.White))
    }
}

private suspend fun callProvider(provider: String, endpoint: String, model: String, key: String, prompt: String): String = withContext(Dispatchers.IO) {
    val url: String
    val body: JSONObject
    if (provider == "Gemini") {
        url = "${endpoint.trimEnd('/')}/$model:generateContent?key=$key"
        body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
    } else {
        url = endpoint
        body = JSONObject().put("model", model).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
    }
    val c = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; connectTimeout = 20000; readTimeout = 45000; doOutput = true
        setRequestProperty("Content-Type", "application/json")
        if (provider != "Gemini") setRequestProperty("Authorization", "Bearer $key")
    }
    c.outputStream.use { it.write(body.toString().toByteArray()) }
    val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
    val response = stream.bufferedReader().use { it.readText() }
    check(c.responseCode in 200..299) { "HTTP ${c.responseCode}: $response" }
    val json = JSONObject(response)
    if (provider == "Gemini") json.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    else json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
}
