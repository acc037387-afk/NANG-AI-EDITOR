package vn.nang.aieditor.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import vn.nang.aieditor.ai.MediaAsset
import vn.nang.aieditor.style.StyleProfile
import vn.nang.aieditor.ui.AppViewModel
import vn.nang.aieditor.ui.SectionCard
import vn.nang.aieditor.ui.theme.NangAmber
import vn.nang.aieditor.ui.theme.NangGreen
import vn.nang.aieditor.ui.theme.NangMuted
import vn.nang.aieditor.ui.theme.NangOrange
import vn.nang.aieditor.ui.theme.NangRed
import vn.nang.aieditor.ui.theme.NangSurfaceHigh

/**
 * TAB DIRECTOR — "con AI tự edit" như trong video TikTok.
 *
 * Bố cục đi theo đúng thứ tự người dùng nghĩ:
 *   1. FOOTAGE   — video của tôi
 *   2. VIDEO MẪU — video tôi muốn giống (để NANG học nhịp cắt, cỡ chữ, cách đặt hook)
 *   3. PHONG CÁCH ĐÃ HỌC — thấy rõ NANG đã hiểu gì, sửa được
 *   4. YÊU CẦU    — một câu tiếng Việt
 *   5. DỰNG       — một nút, ra file mp4
 *
 * Điểm cốt lõi: không có bước nào cần CapCut. Bản 1.4.x hỏng vì toàn bộ "AI edit" chỉ là
 * bấm mù trong CapCut; ở đây bộ dựng native trong app làm hết.
 */
@Composable
fun DirectorScreen(vm: AppViewModel) {
    val context = LocalContext.current

    val footagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> uris.forEach { vm.addMedia(it) } }

    val samplePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> uris.forEach { vm.addSample(it) } }

    val musicPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { vm.addMusic(it) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // ── 1. FOOTAGE ────────────────────────────────────────────────────────────
        item {
            SectionCard(
                title = "1 · FOOTAGE (${vm.media.size})",
                subtitle = "Video gốc của bạn. NANG cắt và ghép trực tiếp trên máy, không tải lên đâu cả."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { footagePicker.launch(arrayOf("video/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Thêm footage", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { musicPicker.launch(arrayOf("audio/*")) }) {
                        Text(vm.musicAsset?.let { "Nhạc: ${it.name.take(12)}" } ?: "Nhạc nền", fontSize = 12.sp)
                    }
                }
                if (vm.media.isEmpty()) {
                    Text(
                        "Chưa có video nào. Bấm “Thêm footage” để chọn từ thư viện.",
                        color = NangMuted, fontSize = 11.sp, lineHeight = 16.sp
                    )
                }
                vm.media.forEach { asset ->
                    AssetRow(asset, onDelete = { vm.removeMedia(asset) })
                }
            }
        }

        // ── 2. VIDEO MẪU ──────────────────────────────────────────────────────────
        item {
            SectionCard(
                title = "2 · VIDEO MẪU (${vm.samples.size})",
                subtitle = "Chọn 1–3 video bạn thấy “hay” — NANG đo nhịp cắt, cỡ chữ, vị trí hook rồi bắt chước."
            ) {
                Button(
                    onClick = { samplePicker.launch(arrayOf("video/*")) },
                    colors = ButtonDefaults.buttonColors(containerColor = NangSurfaceHigh, contentColor = NangOrange)
                ) {
                    Icon(Icons.Filled.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Thêm video mẫu", fontSize = 12.sp)
                }
                vm.samples.forEach { asset ->
                    AssetRow(asset, onDelete = { vm.removeSample(asset) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.learnStyle() },
                        enabled = !vm.busy && vm.samples.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = NangGreen, contentColor = Color.Black)
                    ) { Text("Học phong cách", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    if (vm.styleProfile != null) {
                        TextButton(onClick = { vm.resetStyle() }) {
                            Text("Xoá", color = NangMuted, fontSize = 11.sp)
                        }
                    }
                }
                Text(
                    "Học phong cách chạy được cả khi không có mạng: NANG so sánh từng khung hình " +
                        "để tìm điểm cắt thật, rồi suy ra nhịp cắt và kiểu chữ.",
                    color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                )
            }
        }

        // ── 3. PHONG CÁCH ─────────────────────────────────────────────────────────
        item {
            StyleCard(vm.styleProfile)
        }

        // ── 4. YÊU CẦU ────────────────────────────────────────────────────────────
        item {
            SectionCard(
                title = "4 · BẠN MUỐN GÌ",
                subtitle = "Một câu thôi. Không cần thuật ngữ dựng phim."
            ) {
                OutlinedTextField(
                    value = vm.directorInstruction,
                    onValueChange = { vm.directorInstruction = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            "ví dụ: ghép thành video 30 giây, hook “3 sai lầm khi edit video”, phụ đề tiếng Việt",
                            fontSize = 11.sp
                        )
                    },
                    minLines = 2,
                    maxLines = 4
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.direct(thenRender = true) },
                        enabled = !vm.busy && vm.media.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("DỰNG BẰNG NANG", fontSize = 12.sp, fontWeight = FontWeight.Black)
                    }
                    OutlinedButton(
                        onClick = { vm.direct(thenRender = false) },
                        enabled = !vm.busy && vm.media.isNotEmpty()
                    ) { Text("Chỉ lập kế hoạch", fontSize = 11.sp) }
                }
                Text(
                    "Nút này KHÔNG mở CapCut. Bộ dựng native của NANG giải mã → vẽ → mã hoá " +
                        "ngay trên máy, nên không cần ffmpeg, không cần mạng, không bị chặn.",
                    color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                )
            }
        }

        // ── 5. TIẾN TRÌNH ─────────────────────────────────────────────────────────
        if (vm.busy || vm.progress > 0f) {
            item {
                SectionCard(title = "ĐANG DỰNG") {
                    Text(
                        vm.directorStage.ifBlank { "Đang xử lý…" },
                        color = NangOrange, fontSize = 11.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { vm.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = NangOrange,
                        trackColor = NangSurfaceHigh
                    )
                    Text("${(vm.progress * 100).toInt()}%", color = NangMuted, fontSize = 9.sp)
                }
            }
        }

        // ── 6. KẾT QUẢ ────────────────────────────────────────────────────────────
        vm.result?.let { result ->
            item {
                SectionCard(
                    title = "VIDEO ĐÃ XONG",
                    subtitle = result.videoFile.name
                ) {
                    Text(
                        "Thời lượng ${result.durationMs / 1000}s · " +
                            "${vm.plan?.resolution ?: "1080p"} · ${vm.plan?.aspectRatio ?: "9:16"}",
                        color = NangGreen, fontSize = 11.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val uri = FileProvider.getUriForFile(
                                    context, "${context.packageName}.files", result.videoFile
                                )
                                context.startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "video/mp4"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }, "Chia sẻ video"
                                    )
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NangGreen, contentColor = Color.Black)
                        ) { Text("Chia sẻ", fontSize = 12.sp) }
                        OutlinedButton(onClick = { vm.tab = vn.nang.aieditor.ui.Tab.STUDIO }) {
                            Text("Mở Studio", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // ── 7. NHẬT KÝ ────────────────────────────────────────────────────────────
        if (vm.directorLog.isNotEmpty()) {
            item {
                SectionCard(title = "NHẬT KÝ DIRECTOR") {
                    vm.directorLog.takeLast(18).forEach {
                        Text(it, color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp)
                    }
                }
            }
        }

        vm.lastError?.let { error ->
            item {
                SectionCard(title = "CẦN XỬ LÝ") {
                    Text(error, color = NangRed, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }

        item {
            SectionCard(title = "NẾU VẪN MUỐN DÙNG CAPCUT") {
                Text(
                    "Tab CapCut là đường dự phòng: agent tự bấm trong CapCut. Đường đó cần " +
                        "CapCut đã cài và trợ năng đã bật, và CapCut có thể đổi giao diện bất cứ lúc nào. " +
                        "Tab Director không phụ thuộc vào những thứ đó.",
                    color = NangMuted, fontSize = 10.sp, lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun AssetRow(asset: MediaAsset, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(NangSurfaceHigh, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(asset.name, color = Color.White, fontSize = 12.sp, maxLines = 1)
            Text(
                "${asset.durationMs / 1000}s · ${asset.width}x${asset.height} · " +
                    if (asset.hasAudio) "có tiếng" else "không tiếng",
                color = NangMuted, fontSize = 9.sp
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Filled.Delete, contentDescription = "Xoá", tint = NangRed, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun StyleCard(profile: StyleProfile?) {
    SectionCard(
        title = "3 · PHONG CÁCH NANG ĐÃ HỌC",
        subtitle = if (profile == null) {
            "Chưa học gì — NANG dùng mặc định (nhịp 2.2s, hook 3s, chữ trắng viền đen)."
        } else {
            "Từ ${profile.samples} video mẫu"
        }
    ) {
        val p = profile ?: StyleProfile.default()
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("nhịp ${"%.1f".format(p.cutRhythmSec)}s")
            Chip("±${"%.1f".format(p.cutVarianceSec)}s")
            Chip("hook ${"%.1f".format(p.hookSec)}s")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("chữ ${p.overlayFontSize}px")
            Chip(p.overlayAnimation)
            Chip(p.aspectRatio)
            Chip("nhạc ${(p.musicVolume * 100).toInt()}%")
        }
        if (p.notes.isNotEmpty()) {
            Text(p.notes.joinToString(" · "), color = NangAmber, fontSize = 10.sp, lineHeight = 15.sp)
        }
        Text(
            "Nhịp cắt là khoảng cách trung bình giữa hai lần hình đổi hẳn — đo bằng cách so " +
                "sánh từng khung hình, không phải AI đoán.",
            color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
        )
    }
}

@Composable
private fun Chip(text: String) {
    Text(
        text,
        color = NangOrange,
        fontSize = 9.sp,
        modifier = Modifier.background(NangOrange.copy(alpha = 0.13f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}
