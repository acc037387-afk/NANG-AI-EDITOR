package vn.nang.aieditor.ui.screens

import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import vn.nang.aieditor.capcut.CapCutAccessibilityService
import vn.nang.aieditor.capture.ScreenCaptureService
import vn.nang.aieditor.ui.AppViewModel
import vn.nang.aieditor.ui.SectionCard
import vn.nang.aieditor.ui.theme.NangAmber
import vn.nang.aieditor.ui.theme.NangGreen
import vn.nang.aieditor.ui.theme.NangMuted
import vn.nang.aieditor.ui.theme.NangOrange
import vn.nang.aieditor.ui.theme.NangRed
import vn.nang.aieditor.ui.theme.NangSurfaceHigh

@Composable
fun CapCutScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var connected by remember { mutableStateOf(CapCutAccessibilityService.connected()) }
    var confirmOpen by remember { mutableStateOf(false) }
    var pendingCapture by remember { mutableStateOf(false) }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            ScreenCaptureService.start(context, result.resultCode, result.data!!)
            pendingCapture = true
        }
    }

    LaunchedEffect(pendingCapture) {
        if (pendingCapture) {
            delay(1800)
            val file = ScreenCaptureService.instance?.capture()
            if (file != null) vm.analyzeScreen(file)
            pendingCapture = false
        }
    }

    if (confirmOpen) {
        AlertDialog(
            onDismissRequest = { confirmOpen = false },
            title = { Text("Chạy kịch bản CapCut?") },
            text = {
                Text(
                    "NANG AI sẽ mở CapCut, nhập ${vm.media.size} video, thực hiện các bước trong kế hoạch và có thể bấm Xuất. " +
                        "Bạn có thể dừng bất cứ lúc nào bằng cách thoát app. Không có giao dịch mua nào được thực hiện.",
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmOpen = false; vm.runCapCut() }) { Text("Chạy", color = NangOrange) }
            },
            dismissButton = { TextButton(onClick = { confirmOpen = false }) { Text("Huỷ") } }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
    ) {
        item {
            SectionCard(
                title = "TRỢ NĂNG (ACCESSIBILITY)",
                subtitle = "Bắt buộc để NANG AI bấm nút trong CapCut. Dịch vụ chỉ đọc giao diện khi bạn yêu cầu."
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (connected) "Đã kết nối" else "Chưa bật",
                            color = if (connected) NangGreen else NangRed,
                            fontSize = 13.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (connected) "Có thể điều khiển CapCut" else "Mở Cài đặt → Trợ năng → NANG AI",
                            color = NangMuted, fontSize = 10.sp
                        )
                    }
                    Button(
                        onClick = { vm.openAccessibility() },
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) { Text(if (connected) "Cài đặt" else "Bật trợ năng", fontSize = 11.sp) }
                }
                OutlinedButton(onClick = { connected = CapCutAccessibilityService.connected() }) {
                    Text("Kiểm tra lại", fontSize = 11.sp)
                }
            }
        }

        item {
            SectionCard(title = "MÀN HÌNH HIỆN TẠI", subtitle = "AI đọc các thành phần đang hiển thị để biết đang ở bước nào.") {
                Button(
                    onClick = { vm.refreshScreen() },
                    colors = ButtonDefaults.buttonColors(containerColor = NangSurfaceHigh, contentColor = Color.White)
                ) { Text("Đọc màn hình", fontSize = 11.sp) }
                if (vm.screenSummary.isNotBlank()) {
                    Text(vm.screenSummary, color = NangMuted, fontSize = 10.sp, lineHeight = 15.sp)
                }
                Button(
                    onClick = {
                        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        projectionLauncher.launch(manager.createScreenCaptureIntent())
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                ) { Text("AI nhìn màn hình (chụp + phân tích)", fontSize = 11.sp) }
                vm.visionAnswer?.let {
                    Text(it, color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }

        item {
            SectionCard(
                title = "KỊCH BẢN TỪ KẾ HOẠCH",
                subtitle = vm.plan?.let { "“${it.title}” • ${it.capcut.steps.size} bước" }
                    ?: "Chưa có kế hoạch – tạo ở tab Studio trước."
            ) {
                vm.plan?.capcut?.steps?.forEachIndexed { i, step ->
                    Text("${i + 1}. $step", color = NangMuted, fontSize = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { if (vm.requireConfirm) confirmOpen = true else vm.runCapCut() },
                        enabled = !vm.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) { Text(if (vm.busy) "Đang chạy..." else "Chạy trên CapCut", fontSize = 12.sp) }
                    OutlinedButton(onClick = { vm.refreshScreen() }) { Text("Xem màn hình", fontSize = 11.sp) }
                }
            }
        }

        item {
            SectionCard(title = "TUỲ CHỌN") {
                var pkg by remember { mutableStateOf(vm.capcutPackage) }
                var confirm by remember { mutableStateOf(vm.requireConfirm) }
                NangField("Package CapCut", pkg, { pkg = it })
                Text(
                    "Quốc tế: com.lemon.lvoverseas • Trung Quốc: com.lemon.lv",
                    color = NangMuted, fontSize = 9.sp
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Hỏi trước khi chạy", color = Color.White, fontSize = 12.sp)
                        Text("An toàn hơn khi thao tác trên app khác", color = NangMuted, fontSize = 9.sp)
                    }
                    Switch(checked = confirm, onCheckedChange = { confirm = it })
                }
                Button(
                    onClick = { vm.saveCapCutSettings(pkg, confirm) },
                    colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                ) { Text("Lưu", fontSize = 11.sp) }
            }
        }

        if (vm.capcutLog.isNotEmpty()) {
            item {
                SectionCard(title = "NHẬT KÝ THAO TÁC") {
                    vm.capcutLog.forEach { step ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(
                                if (step.ok) "✓" else "✗",
                                color = if (step.ok) NangGreen else NangRed,
                                fontSize = 11.sp, fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(step.step, color = Color.White, fontSize = 11.sp)
                                Text(step.detail, color = NangMuted, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "LƯU Ý AN TOÀN") {
                Text(
                    "• Không dùng để mua bản quyền, đăng nhập hộ hay đăng video công khai.\n" +
                        "• Giao diện CapCut đổi theo phiên bản; nếu không thấy nút, kịch bản tự dừng và ghi log.\n" +
                        "• Bạn có thể tắt trợ năng bất cứ lúc nào trong Cài đặt hệ thống.",
                    color = NangAmber, fontSize = 10.sp, lineHeight = 15.sp
                )
            }
        }
    }
}
