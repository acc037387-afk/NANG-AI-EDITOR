package vn.nang.aieditor.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.nang.aieditor.ui.AppViewModel
import vn.nang.aieditor.ui.SectionCard
import vn.nang.aieditor.ui.theme.NangGreen
import vn.nang.aieditor.ui.theme.NangMuted
import vn.nang.aieditor.ui.theme.NangOrange
import vn.nang.aieditor.ui.theme.NangRed

@Composable
fun PluginsScreen(vm: AppViewModel) {
    val binaryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let { vm.installBinary(it) } }
    var ffmpegVersion by remember { mutableStateOf(vm.ffmpegVersion()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
    ) {
        item {
            SectionCard(
                title = "CÔNG CỤ",
                subtitle = "FFmpeg là tuỳ chọn: bật burn phụ đề, hiệu ứng màu, scale 1080p. Không nhúng vào APK."
            ) {
                vm.tools.forEach { tool ->
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(tool.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (tool.installed) "Đã cài • ${tool.binary?.absolutePath}"
                                else "Chưa cài • đặt binary arm64 vào ${tool.binary?.parent}",
                                color = if (tool.installed) NangGreen else NangRed, fontSize = 9.sp
                            )
                            if (tool.note.isNotBlank()) Text(tool.note, color = NangMuted, fontSize = 9.sp)
                        }
                    }
                }
                Text("Phiên bản: $ffmpegVersion", color = NangMuted, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { binaryPicker.launch("*/*") },
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) { Text("Cài ffmpeg (chọn file)", fontSize = 11.sp) }
                    OutlinedButton(onClick = { ffmpegVersion = vm.ffmpegVersion() }) {
                        Text("Kiểm tra", fontSize = 11.sp)
                    }
                }
                Text(
                    "Tải ffmpeg arm64 static (ví dụ từ github.com/ffbinaries) rồi chọn file ở đây. " +
                        "App sẽ chmod +x và dùng cho các bước nặng.",
                    color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                )
            }
        }

        item {
            SectionCard(
                title = "PROVIDER PLUGIN (${vm.pluginProviders.size})",
                subtitle = "Thêm endpoint tương thích OpenAI: proxy nội bộ, Ollama, LM Studio, gateway công ty..."
            ) {
                vm.pluginProviders.forEach { p ->
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(p.label, color = Color.White, fontSize = 12.sp)
                            Text("${p.model} • ${p.baseUrl}", color = NangMuted, fontSize = 9.sp)
                        }
                        OutlinedButton(onClick = { vm.removePlugin(p.id.removePrefix("plugin:")) }) {
                            Text("Xoá", fontSize = 10.sp, color = NangRed)
                        }
                    }
                }
                NangField("JSON plugin", vm.pluginJson, { vm.pluginJson = it }, singleLine = false)
                Button(
                    onClick = { vm.installPlugin() },
                    colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                ) { Text("Cài plugin", fontSize = 11.sp) }
                vm.pluginMessage?.let { Text(it, color = NangGreen, fontSize = 10.sp) }
            }
        }

        item {
            SectionCard(title = "KIẾN TRÚC PLUGIN") {
                Text(
                    "• type=provider: id, label, style (openai|gemini|claude), baseUrl, model, apiKey, capabilities[].\n" +
                        "• type=tool: id, label, binary (tên file trong filesDir/bin).\n" +
                        "• File lưu tại filesDir/plugins/*.json, đọc lại mỗi lần mở app.\n" +
                        "• Provider plugin xuất hiện ngay trong AI Manager và dùng được với router/fallback.",
                    color = NangMuted, fontSize = 10.sp, lineHeight = 15.sp
                )
            }
        }
    }
}
