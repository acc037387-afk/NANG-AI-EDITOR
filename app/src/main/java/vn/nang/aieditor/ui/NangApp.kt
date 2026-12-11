package vn.nang.aieditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.nang.aieditor.ui.screens.AiManagerScreen
import vn.nang.aieditor.ui.screens.CapCutScreen
import vn.nang.aieditor.ui.screens.ChatScreen
import vn.nang.aieditor.ui.screens.DirectorScreen
import vn.nang.aieditor.ui.screens.PluginsScreen
import vn.nang.aieditor.ui.screens.StudioScreen
import vn.nang.aieditor.ui.theme.NangBackground
import vn.nang.aieditor.ui.theme.NangGreen
import vn.nang.aieditor.ui.theme.NangMuted
import vn.nang.aieditor.ui.theme.NangOrange
import vn.nang.aieditor.ui.theme.NangRed
import vn.nang.aieditor.ui.theme.NangSurface

private fun iconFor(tab: Tab): ImageVector = when (tab) {
    Tab.CHAT -> Icons.Filled.Chat
    Tab.AI -> Icons.Filled.Tune
    Tab.DIRECTOR -> Icons.Filled.Bolt
    Tab.STUDIO -> Icons.Filled.Movie
    Tab.CAPCUT -> Icons.Filled.AutoFixHigh
    Tab.PLUGIN -> Icons.Filled.Extension
}

@Composable
fun NangRoot(vm: AppViewModel) {
    Scaffold(
        containerColor = NangBackground,
        topBar = { Header(vm) },
        bottomBar = {
            NavigationBar(containerColor = NangSurface) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = vm.tab == tab,
                        onClick = { vm.tab = tab },
                        icon = { Icon(iconFor(tab), contentDescription = tab.label, modifier = Modifier.size(21.dp)) },
                        label = { Text(tab.label, fontSize = 10.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = NangOrange,
                            selectedTextColor = NangOrange,
                            indicatorColor = NangOrange.copy(alpha = 0.14f),
                            unselectedIconColor = NangMuted,
                            unselectedTextColor = NangMuted
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (vm.tab) {
                Tab.CHAT -> ChatScreen(vm)
                Tab.AI -> AiManagerScreen(vm)
                Tab.DIRECTOR -> DirectorScreen(vm)
                Tab.STUDIO -> StudioScreen(vm)
                Tab.CAPCUT -> CapCutScreen(vm)
                Tab.PLUGIN -> PluginsScreen(vm)
            }
        }
    }
}

@Composable
private fun Header(vm: AppViewModel) {
    Column(
        Modifier.fillMaxWidth()
            .background(NangSurface)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "NANG AI EDITOR",
                    color = NangOrange,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )
                Text("MULTI-AI • CAPCUT • RENDER 1080P", color = NangMuted, fontSize = 9.sp, letterSpacing = 0.8.sp)
            }
            StatusPill(vm.status)
        }
        if (vm.busy) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = NangOrange,
                trackColor = NangBackground
            )
        }
    }
}

@Composable
fun StatusPill(text: String) {
    val error = text.contains("Lỗi", true) || text.contains("thất bại", true)
    Row(
        Modifier.background(
            if (error) NangRed.copy(alpha = 0.15f) else NangGreen.copy(alpha = 0.13f),
            RoundedCornerShape(50)
        ).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(6.dp)
                .background(if (error) NangRed else NangGreen, RoundedCornerShape(50))
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text.take(34),
            color = if (error) NangRed else NangGreen,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun SectionCard(
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NangSurface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            content()
        }
    }
}
