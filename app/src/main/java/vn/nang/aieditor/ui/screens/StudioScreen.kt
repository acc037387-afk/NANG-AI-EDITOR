package vn.nang.aieditor.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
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
import vn.nang.aieditor.editor.EditPlan
import vn.nang.aieditor.ui.AppViewModel
import vn.nang.aieditor.ui.SectionCard
import vn.nang.aieditor.ui.theme.NangAmber
import vn.nang.aieditor.ui.theme.NangGreen
import vn.nang.aieditor.ui.theme.NangMuted
import vn.nang.aieditor.ui.theme.NangOrange
import vn.nang.aieditor.ui.theme.NangRed
import vn.nang.aieditor.ui.theme.NangSurfaceHigh

@Composable
fun StudioScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> uris.forEach { vm.addMedia(it) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
    ) {
        item {
            SectionCard(
                title = "MEDIA (${vm.media.size})",
                subtitle = "Video được sao vào bộ nhớ riêng của app để engine đọc trực tiếp."
            ) {
                Button(
                    onClick = { picker.launch(arrayOf("video/*")) },
                    colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Thêm video", fontSize = 12.sp)
                }
                vm.media.forEach { asset ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(NangSurfaceHigh, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(asset.name, color = Color.White, fontSize = 12.sp, maxLines = 1)
                            Text(
                                "${asset.durationMs / 1000}s • ${asset.width}x${asset.height} • " +
                                    if (asset.hasAudio) "có tiếng" else "không tiếng",
                                color = NangMuted, fontSize = 9.sp
                            )
                        }
                        IconButton(onClick = { vm.removeMedia(asset) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = "Xoá", tint = NangRed, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                if (vm.media.isEmpty()) {
                    Text("Chưa có video. Bấm “Thêm video” hoặc chia sẻ video từ Gallery sang NANG AI.", fontSize = 11.sp, color = NangMuted)
                }
            }
        }

        item {
            SectionCard(title = "YÊU CẦU DỰNG", subtitle = "Nói bằng tiếng Việt tự nhiên, càng rõ càng tốt.") {
                NangField(
                    "Ví dụ: ghép 3 clip thành video 30 giây, phụ đề tiếng Việt, nhạc nền nhẹ, mở đầu bằng cảnh biển",
                    vm.instruction,
                    { vm.instruction = it },
                    singleLine = false
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.makePlan() },
                        enabled = !vm.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) { Text(if (vm.plan == null) "Lập kế hoạch" else "Tạo lại", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = { vm.revisePlan() },
                        enabled = !vm.busy && vm.plan != null
                    ) { Text("Chỉnh theo yêu cầu", fontSize = 12.sp) }
                }
            }
        }

        vm.plan?.let { plan ->
            item { PlanCard(plan, vm.planProvider) }
            item {
                SectionCard(title = "XUẤT VIDEO", subtitle = "Cắt → ghép → âm thanh → phụ đề → lưu vào Movies/NANG AI EDITOR.") {
                    if (vm.busy) {
                        LinearProgressIndicator(
                            progress = { vm.progress },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = NangOrange,
                            trackColor = NangSurfaceHigh
                        )
                        Text(
                            "${(vm.progress * 100).toInt()}% • ${vm.progressStage}",
                            color = NangAmber, fontSize = 11.sp
                        )
                    }
                    Button(
                        onClick = { vm.render() },
                        enabled = !vm.busy && vm.media.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (vm.busy) "Đang dựng..." else "Dựng video", fontSize = 13.sp) }
                }
            }
        }

        vm.result?.let { result ->
            item {
                SectionCard(title = "KẾT QUẢ", subtitle = result.videoFile.name) {
                    Text(
                        "Thời lượng ${result.durationMs / 1000}s • ${if (result.usedFfmpeg) "ffmpeg" else "engine gốc"}",
                        color = NangGreen, fontSize = 11.sp
                    )
                    Text(result.videoFile.absolutePath, color = NangMuted, fontSize = 9.sp)
                    result.subtitleFile?.let { Text("Phụ đề: ${it.name}", color = NangMuted, fontSize = 9.sp) }
                    result.transcript?.takeIf { it.isNotBlank() }?.let {
                        Text("Lời thoại: ${it.take(220)}", color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val uri = FileProvider.getUriForFile(
                                    context, "${context.packageName}.files", result.videoFile
                                )
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, "video/mp4")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Mở", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = {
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
                        }) { Text("Chia sẻ", fontSize = 12.sp) }
                    }
                }
            }
        }

        if (vm.renderLog.isNotEmpty()) {
            item {
                SectionCard(title = "NHẬT KÝ RENDER") {
                    vm.renderLog.takeLast(14).forEach {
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
    }
}

@Composable
private fun PlanCard(plan: EditPlan, provider: String?) {
    SectionCard(
        title = plan.title,
        subtitle = plan.summary.ifBlank { "Kế hoạch dựng video" }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(plan.aspectRatio, plan.resolution, "${plan.fps}fps").forEach {
                Text(
                    it,
                    color = NangOrange,
                    fontSize = 9.sp,
                    modifier = Modifier.background(NangOrange.copy(alpha = 0.13f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            provider?.let {
                Text(
                    "AI: $it", color = NangMuted, fontSize = 9.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
                )
            }
        }
        plan.clips.forEachIndexed { index, clip ->
            Row(Modifier.fillMaxWidth()) {
                Text("${index + 1}.", color = NangOrange, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        clip.source.substringAfterLast('/'),
                        color = Color.White, fontSize = 11.sp, maxLines = 1
                    )
                    val range = if (clip.startMs != null || clip.endMs != null)
                        "cắt ${clip.startMs ?: 0}–${clip.endMs ?: "hết"}ms • " else ""
                    Text(
                        range + "chuyển cảnh ${clip.transition} • speed ${clip.speed}x" +
                            if (clip.note.isNotBlank()) " • ${clip.note}" else "",
                        color = NangMuted, fontSize = 9.sp
                    )
                }
            }
        }
        if (plan.subtitles.enabled) {
            Text(
                "Phụ đề: ${plan.subtitles.language} • ${if (plan.subtitles.burnIn) "ghi vào hình" else "xuất .srt"}",
                color = NangGreen, fontSize = 10.sp
            )
        }
        if (plan.audio.backgroundMusic != null || plan.audio.voiceover != null || plan.audio.muteOriginal) {
            Text(
                buildString {
                    plan.audio.backgroundMusic?.let { append("nhạc: ${it.substringAfterLast('/')} ") }
                    plan.audio.voiceover?.let { append("voice: ${it.substringAfterLast('/')} ") }
                    if (plan.audio.muteOriginal) append("tắt tiếng gốc")
                },
                color = NangMuted, fontSize = 10.sp
            )
        }
        if (plan.effects.isNotEmpty()) {
            Text("Hiệu ứng: " + plan.effects.joinToString { "${it.type}(${it.intensity})" }, color = NangMuted, fontSize = 10.sp)
        }
        plan.notes.forEach { Text("• $it", color = NangAmber, fontSize = 10.sp, lineHeight = 14.sp) }
    }
}
