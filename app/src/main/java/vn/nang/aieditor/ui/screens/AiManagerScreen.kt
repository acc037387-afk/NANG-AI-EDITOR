package vn.nang.aieditor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.nang.aieditor.ai.ProviderConfig
import vn.nang.aieditor.ui.AppViewModel
import vn.nang.aieditor.ui.SectionCard
import vn.nang.aieditor.ui.theme.NangAmber
import vn.nang.aieditor.ui.theme.NangGreen
import vn.nang.aieditor.ui.theme.NangMuted
import vn.nang.aieditor.ui.theme.NangOrange
import vn.nang.aieditor.ui.theme.NangRed
import vn.nang.aieditor.ui.theme.NangSurfaceHigh

@Composable
fun AiManagerScreen(vm: AppViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
    ) {
        item {
            SectionCard(
                title = "NHÀ CUNG CẤP AI",
                subtitle = "Thêm khoá cho từng dịch vụ. NANG AI tự chọn model phù hợp và chuyển sang provider khác khi lỗi."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.testProviders() },
                        enabled = !vm.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) { Text("Kiểm tra tất cả", fontSize = 12.sp) }
                    OutlinedButton(onClick = { vm.refreshAll() }) { Text("Làm mới", fontSize = 12.sp) }
                }
                if (!vm.encryptionOk) {
                    Text(
                        "⚠ Thiết bị không hỗ trợ EncryptedSharedPreferences – khoá được lưu ở chế độ thường.",
                        color = NangAmber, fontSize = 11.sp
                    )
                }
                vm.testResult?.let {
                    Text(it, color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }

        items(vm.providers) { provider ->
            ProviderCard(provider = provider, onSave = { key, model, endpoint, enabled ->
                vm.saveProvider(provider, key, model, endpoint, enabled)
            })
        }

        item {
            SectionCard(
                title = "WHISPER (NHẬN DẠNG GIỌNG NÓI)",
                subtitle = "Dùng để tạo phụ đề tự động. Có thể trỏ tới Groq/faster-whisper nếu tương thích OpenAI."
            ) {
                var key by remember { mutableStateOf(vm.whisperKey) }
                var endpoint by remember { mutableStateOf(vm.whisperEndpoint) }
                var model by remember { mutableStateOf(vm.whisperModel) }
                NangField("API key", key, { key = it }, password = true)
                NangField("Endpoint", endpoint, { endpoint = it })
                NangField("Model", model, { model = it })
                Button(
                    onClick = {
                        vm.whisperKey = key
                        vm.whisperEndpoint = endpoint
                        vm.whisperModel = model
                        vm.saveWhisper()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                ) { Text("Lưu Whisper", fontSize = 12.sp) }
            }
        }

        item {
            SectionCard(
                title = "MẶC ĐỊNH KHI XUẤT",
                subtitle = "AI vẫn có thể ghi đè theo yêu cầu trong từng kế hoạch."
            ) {
                Text("Tỉ lệ khung hình", fontSize = 11.sp, color = NangMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("9:16", "16:9", "1:1", "4:5").forEach { ratio ->
                        FilterChip(
                            selected = vm.defaultAspect == ratio,
                            onClick = { vm.saveDefaults(ratio, vm.defaultResolution) },
                            label = { Text(ratio, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NangOrange.copy(alpha = 0.2f),
                                selectedLabelColor = NangOrange
                            )
                        )
                    }
                }
                Text("Độ phân giải", fontSize = 11.sp, color = NangMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("720p", "1080p", "4k").forEach { res ->
                        FilterChip(
                            selected = vm.defaultResolution == res,
                            onClick = { vm.saveDefaults(vm.defaultAspect, res) },
                            label = { Text(res, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NangOrange.copy(alpha = 0.2f),
                                selectedLabelColor = NangOrange
                            )
                        )
                    }
                }
                Text(
                    "Khoá API chỉ nằm trên máy này. Không chia sẻ APK đã nhập khoá cho người khác.",
                    fontSize = 10.sp, color = NangMuted
                )
            }
        }
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderConfig,
    onSave: (String, String, String, Boolean) -> Unit
) {
    var key by remember(provider.id) { mutableStateOf(provider.apiKey) }
    var model by remember(provider.id) { mutableStateOf(provider.model) }
    var endpoint by remember(provider.id) { mutableStateOf(provider.baseUrl) }
    var enabled by remember(provider.id) { mutableStateOf(provider.enabled) }
    val ready = key.isNotBlank()

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(provider.label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    provider.capabilities.joinToString(" • "),
                    color = NangMuted, fontSize = 9.sp
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ready) "SẴN SÀNG" else "THIẾU KEY",
                    color = if (ready) NangGreen else NangRed,
                    fontSize = 9.sp, fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    modifier = Modifier.size(38.dp, 24.dp),
                    colors = SwitchDefaults.colors(checkedThumbColor = NangOrange)
                )
            }
        }
        NangField("API key", key, { key = it }, password = true)
        NangField("Model", model, { model = it })
        NangField("Endpoint", endpoint, { endpoint = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onSave(key, model, endpoint, enabled) },
                colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black),
                modifier = Modifier.height(36.dp)
            ) { Text("Lưu", fontSize = 12.sp) }
            AssistChip(
                onClick = { model = defaultModelFor(provider.id) },
                label = { Text("Model gợi ý", fontSize = 10.sp) },
                colors = AssistChipDefaults.assistChipColors(labelColor = NangMuted)
            )
            if (provider.vision) {
                AssistChip(
                    onClick = {},
                    label = { Text("Vision", fontSize = 10.sp) },
                    colors = AssistChipDefaults.assistChipColors(labelColor = NangGreen)
                )
            }
        }
    }
}

private fun defaultModelFor(id: String): String = when (id) {
    "openai" -> "gpt-4o-mini"
    "gemini" -> "gemini-3.5-flash"
    "claude" -> "claude-3-5-sonnet-latest"
    "deepseek" -> "deepseek-chat"
    "grok" -> "grok-2-latest"
    else -> "gpt-4o-mini"
}

@Composable
fun NangField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    password: Boolean = false,
    singleLine: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = singleLine,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = NangSurfaceHigh,
            unfocusedContainerColor = NangSurfaceHigh,
            focusedBorderColor = NangOrange.copy(alpha = 0.6f),
            unfocusedBorderColor = Color.Transparent,
            focusedLabelColor = NangOrange,
            unfocusedLabelColor = NangMuted
        )
    )
}
