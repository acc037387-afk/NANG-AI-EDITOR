package vn.nang.aieditor.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val NangOrange = Color(0xFFFF8A32)
val NangOrangeDeep = Color(0xFFE86A12)
val NangBackground = Color(0xFF0B0C10)
val NangSurface = Color(0xFF16181F)
val NangSurfaceHigh = Color(0xFF1F222C)
val NangOutline = Color(0xFF2C3040)
val NangText = Color(0xFFF2F3F7)
val NangMuted = Color(0xFF9AA0B0)
val NangGreen = Color(0xFF43D17A)
val NangRed = Color(0xFFFF5C5C)
val NangAmber = Color(0xFFFFC65C)

private val scheme = darkColorScheme(
    primary = NangOrange,
    onPrimary = Color(0xFF1A0E00),
    primaryContainer = NangOrangeDeep,
    secondary = NangAmber,
    background = NangBackground,
    onBackground = NangText,
    surface = NangSurface,
    onSurface = NangText,
    surfaceVariant = NangSurfaceHigh,
    onSurfaceVariant = NangMuted,
    outline = NangOutline,
    error = NangRed
)

private val typography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = NangText),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = NangText),
    bodyMedium = TextStyle(fontSize = 14.sp, color = NangText, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, color = NangMuted, lineHeight = 17.sp),
    labelSmall = TextStyle(fontSize = 11.sp, color = NangMuted, fontWeight = FontWeight.Medium)
)

@Composable
fun NangTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION")
    isSystemInDarkTheme()
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
