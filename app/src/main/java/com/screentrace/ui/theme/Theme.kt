package com.screentrace.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 配色刻意保持中性克制：这是一个记录工具，界面不应该是主角。
 * 数据本身（应用图标、时长条）承担视觉重量，Chrome 部分尽量低对比。
 */
private val Ink = Color(0xFF15181E)
private val InkSoft = Color(0xFF5C6472)
private val Line = Color(0xFFE4E7EC)
private val Canvas = Color(0xFFF6F7F9)
private val Card = Color(0xFFFFFFFF)

private val Brand = Color(0xFF3B6EF6)
private val BrandSoft = Color(0xFFE3EBFF)
private val Teal = Color(0xFF0E9F8E)
private val Amber = Color(0xFFE0A33E)
private val Danger = Color(0xFFD9484A)

private val LightColors = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = BrandSoft,
    onPrimaryContainer = Color(0xFF0B2A6B),
    secondary = Teal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6F2EE),
    onSecondaryContainer = Color(0xFF07403A),
    tertiary = Amber,
    onTertiary = Color.White,
    background = Canvas,
    onBackground = Ink,
    surface = Card,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEFF1F5),
    onSurfaceVariant = InkSoft,
    outline = Line,
    outlineVariant = Color(0xFFEDEFF3),
    error = Danger,
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FAEFF),
    onPrimary = Color(0xFF0A1B3D),
    primaryContainer = Color(0xFF1E3466),
    onPrimaryContainer = Color(0xFFD6E2FF),
    secondary = Color(0xFF5FD6C6),
    onSecondary = Color(0xFF00332D),
    secondaryContainer = Color(0xFF11443D),
    onSecondaryContainer = Color(0xFFC7F2EA),
    tertiary = Color(0xFFF0C076),
    onTertiary = Color(0xFF3A2600),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFE9EBF0),
    surface = Color(0xFF171A20),
    onSurface = Color(0xFFE9EBF0),
    surfaceVariant = Color(0xFF23272F),
    onSurfaceVariant = Color(0xFF9AA2B0),
    outline = Color(0xFF343A45),
    outlineVariant = Color(0xFF262B33),
    error = Color(0xFFFF8A8C),
    onError = Color(0xFF3B0A0B)
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 15.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun ScreenTraceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content
    )
}

/** 应用使用时长的语义色：长用时偏暖，短用时偏冷，便于扫视。 */
@Composable
fun usageTint(ratio: Float): Color {
    val dark = isSystemInDarkTheme()
    return when {
        ratio >= 0.66f -> if (dark) Color(0xFFF0A8A9) else Color(0xFFD9484A)
        ratio >= 0.33f -> if (dark) Color(0xFFF0C076) else Color(0xFFE0A33E)
        else -> if (dark) Color(0xFF8FAEFF) else Color(0xFF3B6EF6)
    }
}
