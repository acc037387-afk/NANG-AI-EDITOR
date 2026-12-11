package vn.nang.aieditor.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import vn.nang.aieditor.ui.theme.NangText

@Composable
fun CapCutScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var connected by remember { mutableStateOf(CapCutAccessibilityService.connected()) }
    var enabled by remember { mutableStateOf(CapCutAccessibilityService.enabledInSettings(context)) }
    var activePkg by remember { mutableStateOf("") }
    var confirmOpen by remember { mutableStateOf(false) }
    var pendingCapture by remember { mutableStateOf(false) }
    var pendingProjection by remember { mutableStateOf(false) }
    var capState by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Trạng thái trợ năng được làm mới liên tục: trước đây chỉ đọc một lần lúc
    // mở màn hình nên sau khi người dùng bật trợ năng trong Cài đặt, app vẫn
    // hiển thị "Chưa bật" và không làm gì.
    LaunchedEffect(Unit) {
        while (true) {
            connected = CapCutAccessibilityService.connected()
            enabled = CapCutAccessibilityService.enabledInSettings(context)
            activePkg = CapCutAccessibilityService.instance?.activePackage().orEmpty()
            val svc = ScreenCaptureService.instance
            val err = ScreenCaptureService.lastError
            capState = when {
                svc?.isReady() == true -> "✓ Đang chia sẻ màn hình — sẵn sàng chụp"
                err != null -> "✗ $err"
                svc != null -> "… Service đang khởi động"
                else -> ""
            }
            delay(1_000)
        }
    }

    // Khi có bước mới, cuộn tới thẻ nhật ký (ngay dưới thẻ trợ năng).
    LaunchedEffect(vm.capcutLog.size) {
        if (vm.capcutLog.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(1) }
        }
    }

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
            pendingCapture = false
            vm.captureAndAnalyze()
        }
    }

    // Android 13+ : foreground service của MediaProjection cần quyền thông báo,
    // nếu không người dùng không thấy thông báo và service dễ bị hệ thống dừng.
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { pendingProjection = true }

    val launchProjection: () -> Unit = {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    LaunchedEffect(pendingProjection) {
        if (pendingProjection) {
            pendingProjection = false
            launchProjection()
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
        state = listState,
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // ═══════════════════════════════════════════════════════════════════
        // CHẾ ĐỘ TỰ HÀNH — trái tim của bản 1.4.0
        // Không có kịch bản cố định. Agent tự đọc màn hình, tự nghĩ, tự bấm,
        // tự kiểm tra kết quả và tự đổi chiến thuật khi bị chặn.
        // ═══════════════════════════════════════════════════════════════════
        item {
            SectionCard(
                title = "TỰ HÀNH TRONG CAPCUT",
                subtitle = "Bạn chỉ cần nói mục tiêu. Agent tự nhìn màn hình, tự quyết định " +
                    "bấm gì, tự kiểm tra màn hình có đổi không rồi tự ứng biến — " +
                    "không chạy theo một kịch bản cứng."
            ) {
                OutlinedTextField(
                    value = vm.agentGoal,
                    onValueChange = { vm.agentGoal = it },
                    label = { Text("Mục tiêu của bạn") },
                    placeholder = { Text("VD: tạo dự án mới, chèn video, cắt bớt đoạn đầu, thêm chữ") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !vm.agentRunning,
                    minLines = 2,
                    maxLines = 4
                )
                Spacer(Modifier.height(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { vm.runAutonomous() },
                        enabled = !vm.agentRunning,
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange),
                        modifier = Modifier.weight(1f)
                    ) { Text(if (vm.agentRunning) "Đang tự hành…" else "Để AI tự làm") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { vm.stopAutonomous() },
                        enabled = vm.agentRunning
                    ) { Text("Dừng") }
                }

                if (vm.agentRunning && vm.agentStepMode) {
                    OutlinedButton(
                        onClick = { vm.agentContinue() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Cho chạy bước tiếp") }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (vm.agentVision) "Nhìn màn hình: BẬT" else "Nhìn màn hình: TẮT",
                            color = if (vm.agentVision) NangGreen else NangMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Bật: AI chụp ảnh CapCut để hiểu cả vùng canvas và dòng thời gian. " +
                                "Tắt: chỉ đọc cây giao diện (nhanh, rẻ hơn).",
                            fontSize = 10.sp,
                            color = NangMuted
                        )
                    }
                    Switch(
                        checked = vm.agentVision,
                        onCheckedChange = { vm.toggleAgentVision(it) },
                        enabled = !vm.agentRunning
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (vm.agentStepMode) "Dừng sau mỗi bước: BẬT"
                            else "Dừng sau mỗi bước: TẮT",
                            color = if (vm.agentStepMode) NangGreen else NangMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Bật để bạn xem từng bước AI định làm gì trước khi nó bấm.",
                            fontSize = 10.sp,
                            color = NangMuted
                        )
                    }
                    Switch(
                        checked = vm.agentStepMode,
                        onCheckedChange = { vm.toggleAgentStepMode(it) },
                        enabled = !vm.agentRunning
                    )
                }

                if (vm.agentStatus.isNotBlank()) {
                    Text(
                        vm.agentStatus,
                        fontSize = 12.sp,
                        color = NangAmber,
                        fontWeight = FontWeight.Bold
                    )
                }
                vm.agentOutcome?.let {
                    Text(it, fontSize = 12.sp, color = NangGreen, fontWeight = FontWeight.Bold)
                }

                if (vm.agentLog.isNotEmpty()) {
                    Text(
                        "SUY NGHĨ CỦA AI (${vm.agentLog.size})",
                        fontSize = 10.sp,
                        color = NangMuted,
                        fontWeight = FontWeight.Bold
                    )
                    vm.agentLog.asReversed().take(30).forEach { line ->
                        Text(
                            line,
                            fontSize = 11.sp,
                            color = if (line.startsWith("[X]")) NangRed
                            else if (line.startsWith("[OK]")) NangGreen
                            else NangText
                        )
                    }
                }

                // ── TỰ KIỂM TRA + LẤY NHẬT KÝ KHÔNG CẦN GỬI TỆP (v1.4.2) ──
                // Người dùng báo "không gửi được file". Nên ở đây không có tệp nào:
                // bấm Tự kiểm tra → bấm Sao chép → dán thẳng vào chat.
                Text(
                    "CHẨN ĐOÁN",
                    fontSize = 10.sp,
                    color = NangMuted,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Bấm \"Tự kiểm tra\" để app tự khám: quyền trợ năng, quyền chạm, chụp màn hình, " +
                        "cây giao diện đọc được, model AI. Rồi bấm \"Sao chép\" và dán vào chat — " +
                        "không cần gửi tệp nào.",
                    fontSize = 10.sp,
                    color = NangMuted
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { vm.runDiagnostics() },
                        enabled = !vm.agentDiagBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = NangGreen),
                        modifier = Modifier.weight(1f)
                    ) { Text(if (vm.agentDiagBusy) "Đang khám…" else "Tự kiểm tra", fontSize = 12.sp) }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { vm.copyAgentLog() },
                        modifier = Modifier.weight(1f)
                    ) { Text("Sao chép", fontSize = 12.sp) }
                }
                OutlinedButton(
                    onClick = { vm.shareAgentLog() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Chia sẻ nhật ký qua Zalo / Telegram / Ghi chú", fontSize = 11.sp) }

                if (vm.agentDiag.isNotBlank()) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            vm.agentDiag,
                            fontSize = 10.sp,
                            color = NangText,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                        )
                    }
                }

                OutlinedButton(onClick = { vm.clearAgentMemory() }) {
                    Text("Xoá trí nhớ của agent", fontSize = 11.sp)
                }
            }
        }

        item {
            SectionCard(
                title = "TRỢ NĂNG (ACCESSIBILITY)",
                subtitle = "Bắt buộc để NANG AI đọc và bấm nút trong CapCut. Dịch vụ chỉ đọc giao diện khi bạn yêu cầu."
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val label = when {
                            connected -> "Đã kết nối"
                            enabled -> "Đã bật – đang kết nối lại"
                            else -> "Chưa bật"
                        }
                        val color = when {
                            connected -> NangGreen
                            enabled -> NangAmber
                            else -> NangRed
                        }
                        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                connected && activePkg.isNotBlank() -> "Đang thấy: $activePkg"
                                connected -> "Có thể điều khiển CapCut"
                                enabled -> "Tắt rồi bật lại NANG AI EDITOR trong Trợ năng"
                                else -> "Cài đặt → Trợ năng → NANG AI EDITOR"
                            },
                            color = NangMuted, fontSize = 10.sp
                        )
                    }
                    Button(
                        onClick = { vm.openAccessibility() },
                        colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                    ) { Text(if (connected) "Cài đặt" else "Bật trợ năng", fontSize = 11.sp) }
                }
                if (!connected) {
                    Text(
                        "Nếu công tắc trợ năng bị mờ: vào App info → ⋮ → “Cho phép cài đặt bị hạn chế” rồi bật lại.",
                        color = NangAmber, fontSize = 9.sp, lineHeight = 13.sp
                    )
                }

                // ── TÌNH TRẠNG CỬ CHỈ THẬT ────────────────────────────────────
                // Đây là chỗ người dùng thấy ngay app có CHẠM ĐƯỢC màn hình hay không,
                // thay vì báo "đã bấm" một cách giả tạo.
                var gestureLine by remember { mutableStateOf("") }
                var tapResult by remember { mutableStateOf("") }
                LaunchedEffect(connected) {
                    while (true) {
                        gestureLine = CapCutAccessibilityService.instance?.gestureStatus().orEmpty()
                        delay(1500)
                    }
                }
                if (gestureLine.isNotBlank()) {
                    val bad = gestureLine.contains("THIẾU") || gestureLine.contains("lỗi")
                    Text(
                        "Cử chỉ: $gestureLine",
                        color = if (bad) NangRed else NangGreen,
                        fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val svc = CapCutAccessibilityService.instance
                        if (svc == null) {
                            tapResult = "Chưa kết nối trợ năng."
                        } else {
                            tapResult = "Đang chạm thử..."
                            vm.testTap { ok, msg -> tapResult = msg }
                        }
                    }) { Text("Chạm thử màn hình", fontSize = 11.sp) }
                }
                if (tapResult.isNotBlank()) {
                    Text(
                        tapResult,
                        color = if (tapResult.contains("✓")) NangGreen else NangRed,
                        fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        connected = CapCutAccessibilityService.connected()
                        enabled = CapCutAccessibilityService.enabledInSettings(context)
                        vm.readScreen()
                    }) { Text("Kiểm tra + đọc màn hình", fontSize = 11.sp) }
                    Button(
                        onClick = { vm.selfTest() },
                        colors = ButtonDefaults.buttonColors(containerColor = NangAmber, contentColor = Color.Black)
                    ) { Text("Tự kiểm tra", fontSize = 11.sp) }
                }
            }
        }

        // ───────────────────────────────────────────────────────────────
        // THẺ ĐIỀU KHIỂN TỪNG BƯỚC + BẢNG NỔI
        //
        // Người dùng phản ánh: "bấm Chạy trên CapCut rồi rất khó thao tác".
        // Nguyên nhân: kịch bản chạy liền 7–15 bước, CapCut chiếm toàn màn hình,
        // app NANG bị đẩy xuống nền nên không còn nút nào để bấm.
        // Thẻ này + bảng nổi cho phép dừng lại xem, rồi mới đi tiếp.
        // ───────────────────────────────────────────────────────────────
        item {
            SectionCard(
                title = "ĐIỀU KHIỂN TỪNG BƯỚC",
                subtitle = "Dừng sau mỗi hành động để bạn kịp xem CapCut đang ở đâu, rồi mới đi tiếp."
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (vm.stepByStep) "Từng bước: BẬT" else "Từng bước: TẮT",
                            color = if (vm.stepByStep) NangGreen else NangMuted,
                            fontSize = 12.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (vm.stepByStep)
                                "Kịch bản dừng chờ bạn bấm \"Bước tiếp\"."
                            else
                                "Kịch bản chạy liền không dừng.",
                            color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                        )
                    }
                    Switch(checked = vm.stepByStep, onCheckedChange = { vm.setStepMode(it) })
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.continueStep() },
                        enabled = vm.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NangGreen, contentColor = Color.Black
                        )
                    ) { Text("▶ Bước tiếp", fontSize = 11.sp) }
                    Button(
                        onClick = { vm.stopRun() },
                        enabled = vm.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NangRed, contentColor = Color.White
                        )
                    ) { Text("■ Dừng", fontSize = 11.sp) }
                }

                // ── Bảng nổi ──
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (vm.floatingPanelOn) "Bảng nổi: ĐANG BẬT"
                            else "Bảng nổi: TẮT",
                            color = if (vm.floatingPanelOn) NangGreen else NangMuted,
                            fontSize = 12.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Bảng nổi nằm TRÊN màn hình CapCut, có nút Bước tiếp / Dừng / " +
                                "chạm / vuốt — dùng khi app NANG đã bị đẩy xuống nền.",
                            color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                        )
                    }
                    Switch(
                        checked = vm.floatingPanelOn,
                        onCheckedChange = { vm.toggleFloatingPanel() }
                    )
                }
                if (!vm.overlayAllowed) {
                    Text(
                        "⚠ Cần quyền \"Hiển thị trên ứng dụng khác\" để bật bảng nổi.",
                        color = NangAmber, fontSize = 9.sp, lineHeight = 13.sp
                    )
                    OutlinedButton(onClick = { vm.requestOverlayPermission() }) {
                        Text("Cấp quyền vẽ trên app khác", fontSize = 11.sp)
                    }
                }
                LaunchedEffect(Unit) {
                    while (true) {
                        vm.refreshOverlayState()
                        delay(1_000)
                    }
                }
            }
        }

        if (vm.capcutLog.isNotEmpty()) {
            item {
                SectionCard(
                    title = "NHẬT KÝ THAO TÁC" + if (vm.busy) " • ĐANG CHẠY" else "",
                    subtitle = "Mới nhất ở trên • ${vm.capcutLog.size} bước"
                ) {
                    vm.capcutLog.asReversed().take(24).forEach { step ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(
                                when {
                                    step.progress -> "…"
                                    step.ok -> "✓"
                                    else -> "✗"
                                },
                                color = when {
                                    step.progress -> NangAmber
                                    step.ok -> NangGreen
                                    else -> NangRed
                                },
                                fontSize = 11.sp, fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(step.step, color = Color.White, fontSize = 11.sp)
                                Text(step.detail, color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp)
                            }
                        }
                    }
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
                    OutlinedButton(onClick = { vm.launchCapCut() }, enabled = !vm.busy) {
                        Text("Mở CapCut", fontSize = 11.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.readScreen() }) { Text("Đọc màn hình", fontSize = 11.sp) }
                    OutlinedButton(onClick = { vm.diagnoseCapCut() }) { Text("Chẩn đoán CapCut", fontSize = 11.sp) }
                }
            }
        }

        // ───────────────────────────────────────────────────────────────
        // THẺ THAO TÁC TAY
        //
        // Người dùng phản ánh: "không tương tác được với CapCut để chỉnh sửa
        // video thực sự". Khi AI không tìm thấy nút (CapCut đổi giao diện, hoặc
        // nút nằm trong cửa sổ phụ), người dùng vẫn phải tự bấm được. Thẻ này
        // đưa các cử chỉ thật (chạm / vuốt / cuộn) ra tay người dùng.
        // ───────────────────────────────────────────────────────────────
        // ─────────────────────────────────────────────────────────────
        // HỌC NÚT CAPCUT
        //
        // Người dùng: "vào được chỉnh sửa rồi nhưng lại không biết làm gì tiếp, cứ bị
        // mắc kẹt ở phần phụ đề… phải tạo cho nó học các nút".
        //
        // Thẻ này cho người dùng DẠY app: bật chế độ học, mở CapCut, tự tay bấm đúng
        // các nút một lần. Mỗi cú bấm được ghi lại kèm màn hình và toạ độ, nên lần sau
        // agent đi đúng đường đó thay vì mò.
        // ─────────────────────────────────────────────────────────────
        item {
            LaunchedEffect(Unit) { vm.refreshKnowledge() }
            SectionCard(
                title = "HỌC NÚT CAPCUT",
                subtitle = "Bật chế độ học → mở CapCut → tự tay bấm đúng các nút một lần " +
                    "(Phụ đề → Tự động tạo phụ đề → Tạo → Xong). NANG sẽ nhớ để tự làm lần sau."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (vm.learnMode) "Chế độ học đang BẬT" else "Chế độ học đang TẮT",
                            color = if (vm.learnMode) NangGreen else NangMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (vm.learnMode)
                                "Mọi cú bấm của bạn trong CapCut đều được ghi lại."
                            else
                                "Bật lên rồi thao tác tay trong CapCut để dạy NANG.",
                            color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                        )
                    }
                    Switch(checked = vm.learnMode, onCheckedChange = { vm.toggleLearnMode(it) })
                }

                Text(
                    "Đã học: ${vm.knowledgeCount} nút",
                    color = NangText, fontSize = 11.sp, fontWeight = FontWeight.Bold
                )

                if (vm.learnedTaps.isNotEmpty()) {
                    Text("Vừa học:", color = NangMuted, fontSize = 9.sp)
                    vm.learnedTaps.forEach {
                        Text("• $it", color = NangGreen, fontSize = 9.sp, lineHeight = 13.sp)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.refreshKnowledge() }) {
                        Text("Làm mới", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { vm.copyKnowledge() }) {
                        Text("Sao chép kho", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { vm.clearKnowledge() }) {
                        Text("Xoá kho", fontSize = 11.sp)
                    }
                }

                if (vm.knowledgeText.isNotBlank()) {
                    Text(
                        vm.knowledgeText,
                        color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                    )
                }
            }
        }

        // ─────────────────────────────────────────────────────────────
        // CHẠY KỸ NĂNG TRỰC TIẾP
        //
        // Sửa đúng lỗi "kẹt ở phần phụ đề": bấm một nút là chạy cả quy trình
        // (mở bảng → tự động tạo → chọn ngôn ngữ → Tạo → CHỜ nhận dạng → Xong).
        // ─────────────────────────────────────────────────────────────
        item {
            SectionCard(
                title = "CHẠY KỸ NĂNG TRỰC TIẾP",
                subtitle = "Không cần kịch bản AI. Mở CapCut, vào dự án, rồi bấm nút dưới đây."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.runSkill("auto_captions") },
                        enabled = !vm.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NangOrange, contentColor = Color.Black
                        )
                    ) { Text("Chạy phụ đề", fontSize = 12.sp) }
                    Button(
                        onClick = { vm.runSkill("export") },
                        enabled = !vm.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NangSurfaceHigh, contentColor = NangText
                        )
                    ) { Text("Xuất video", fontSize = 12.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.runSkill("add_music") }, enabled = !vm.busy) {
                        Text("Thêm nhạc", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { vm.runSkill("trim") }, enabled = !vm.busy) {
                        Text("Cắt", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { vm.runSkill("ratio") }, enabled = !vm.busy) {
                        Text("Tỉ lệ", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { vm.runSkill("effects") }, enabled = !vm.busy) {
                        Text("Hiệu ứng", fontSize = 11.sp)
                    }
                }
                Text(
                    "Kỹ năng phụ đề chờ tới 120 giây cho CapCut nhận dạng giọng nói — " +
                        "đây là chỗ bản cũ bỏ qua nên bạn thấy nó \"đứng hình\".",
                    color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                )
            }
        }

        item {
            SectionCard(
                title = "THAO TÁC TAY",
                subtitle = "Tự chạm / vuốt / cuộn trên CapCut khi AI không tìm thấy nút. Cần bật trợ năng."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.manualTap(0.5f, 0.5f) },
                        enabled = !vm.manualBusy
                    ) { Text("Chạm tâm", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = { vm.manualTap(0.5f, 0.94f) },
                        enabled = !vm.manualBusy
                    ) { Text("Chạm đáy", fontSize = 11.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.manualSwipe(0.82f, 0.5f, 0.18f, 0.5f) },
                        enabled = !vm.manualBusy
                    ) { Text("Vuốt ngang ←", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = { vm.manualSwipe(0.5f, 0.75f, 0.5f, 0.30f) },
                        enabled = !vm.manualBusy
                    ) { Text("Vuốt dọc ↑", fontSize = 11.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.manualScrollToolbar(false) },
                        enabled = !vm.manualBusy
                    ) { Text("◀ Thanh công cụ", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = { vm.manualScrollToolbar(true) },
                        enabled = !vm.manualBusy
                    ) { Text("Thanh công cụ ▶", fontSize = 11.sp) }
                }

                // ── Chẩn đoán: dump MỌI cửa sổ ──
                OutlinedButton(
                    onClick = { vm.dumpAllWindows() },
                    enabled = !vm.manualBusy
                ) { Text("Dump mọi cửa sổ (chẩn đoán nút)", fontSize = 11.sp) }
                Text(
                    "CapCut dùng nhiều cửa sổ (PopupWindow / Dialog / BottomSheet). " +
                        "Bản 1.3.0 đọc TẤT CẢ cửa sổ nên nút trong hộp thoại cũng bấm được. " +
                        "Nếu vẫn thiếu nút, bấm Dump rồi gửi nội dung cho nhóm phát triển.",
                    color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                )
                vm.dumpText?.let { dump ->
                    Text(
                        dump.lines().take(40).joinToString("\n"),
                        color = NangMuted, fontSize = 8.sp, lineHeight = 11.sp
                    )
                    Text(
                        "… ${dump.lines().size} dòng tổng cộng",
                        color = NangAmber, fontSize = 8.sp
                    )
                }
            }
        }

        item {
            SectionCard(title = "MÀN HÌNH HIỆN TẠI", subtitle = "AI đọc các thành phần đang hiển thị để biết đang ở bước nào.") {
                if (vm.screenSummary.isNotBlank()) {
                    Text(vm.screenSummary, color = NangMuted, fontSize = 10.sp, lineHeight = 15.sp)
                }
                Button(
                    onClick = {
                        val needNotif = Build.VERSION.SDK_INT >= 33 &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                            PackageManager.PERMISSION_GRANTED
                        if (needNotif) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            launchProjection()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NangOrange, contentColor = Color.Black)
                ) { Text("AI nhìn màn hình (chụp + phân tích)", fontSize = 11.sp) }
                if (capState.isNotBlank()) {
                    Text(
                        capState,
                        color = if (capState.startsWith("✗")) NangRed else NangGreen,
                        fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
                vm.visionAnswer?.let {
                    Text(it, color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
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

                // ── Sao lưu cấu hình ─────────────────────────────────────
                // Bản 1.3.1 buộc gỡ bản cũ một lần (chữ ký APK khác nhau), mà
                // gỡ app là mất API key. Hai nút này để mang cấu hình sang.
                Text(
                    "Sao lưu cấu hình (API key, model, tuỳ chọn)",
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    "Dùng khi cài bản mới phải gỡ bản cũ: bấm Xuất → dán vào ghi chú → " +
                        "cài bản mới → bấm Nhập.",
                    color = NangMuted, fontSize = 9.sp, lineHeight = 13.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.exportSettingsToClipboard() }) {
                        Text("Xuất", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { vm.importSettingsFromClipboard() }) {
                        Text("Nhập", fontSize = 11.sp)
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
