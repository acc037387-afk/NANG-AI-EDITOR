package vn.nang.aieditor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.nang.aieditor.ui.AppViewModel
import vn.nang.aieditor.ui.theme.NangBackground
import vn.nang.aieditor.ui.theme.NangMuted
import vn.nang.aieditor.ui.theme.NangOrange
import vn.nang.aieditor.ui.theme.NangRed
import vn.nang.aieditor.ui.theme.NangSurface
import vn.nang.aieditor.ui.theme.NangSurfaceHigh

@Composable
fun ChatScreen(vm: AppViewModel) {
    val listState = rememberLazyListState()
    LaunchedEffect(vm.chat.size) {
        if (vm.chat.isNotEmpty()) listState.animateScrollToItem(vm.chat.size - 1)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
        ) {
            items(vm.chat) { message ->
                val isUser = message.role == "user"
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                ) {
                    Column(
                        Modifier.fillMaxWidth(0.9f)
                            .background(
                                when {
                                    isUser -> NangOrange.copy(alpha = 0.16f)
                                    message.isError -> NangRed.copy(alpha = 0.14f)
                                    else -> NangSurface
                                },
                                RoundedCornerShape(
                                    topStart = 14.dp, topEnd = 14.dp,
                                    bottomStart = if (isUser) 14.dp else 3.dp,
                                    bottomEnd = if (isUser) 3.dp else 14.dp
                                )
                            )
                            .padding(12.dp)
                    ) {
                        Text(
                            if (isUser) "BẠN" else "NANG AI",
                            fontSize = 9.sp,
                            color = if (isUser) NangOrange else NangMuted,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(message.text, color = Color.White, fontSize = 14.sp, lineHeight = 20.sp)
                        if (message.meta != null) {
                            Spacer(Modifier.height(6.dp))
                            Text("qua ${message.meta}", fontSize = 9.sp, color = NangMuted)
                        }
                    }
                }
            }
            if (vm.busy) {
                item {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = NangOrange, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Đang xử lý...", color = NangMuted, fontSize = 12.sp)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(NangSurface).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = vm.chatInput,
                onValueChange = { vm.chatInput = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Hỏi NANG AI hoặc mô tả video bạn muốn...", fontSize = 13.sp) },
                maxLines = 4,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = NangSurfaceHigh,
                    unfocusedContainerColor = NangSurfaceHigh,
                    focusedBorderColor = NangOrange.copy(alpha = 0.5f),
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(46.dp)
                    .background(if (vm.busy) NangSurfaceHigh else NangOrange, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                IconButton(onClick = { vm.sendChat() }, enabled = !vm.busy) {
                    Icon(Icons.Filled.Send, contentDescription = "Gửi", tint = NangBackground)
                }
            }
        }
    }
}
