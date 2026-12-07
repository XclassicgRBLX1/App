package com.mediagrab.downloader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediagrab.downloader.model.ThemeMode

class Accent(val name: String, val color: Color, val secondary: Color)

val Accents = listOf(
    Accent("Violet", Color(0xFF7C5CFF), Color(0xFF22D3EE)),
    Accent("Ocean", Color(0xFF2F8CFF), Color(0xFF34D399)),
    Accent("Rose", Color(0xFFFF4D7D), Color(0xFFFFB86B)),
    Accent("Emerald", Color(0xFF10B981), Color(0xFF60A5FA)),
    Accent("Amber", Color(0xFFF59E0B), Color(0xFFF472B6)),
    Accent("Mono", Color(0xFF9CA3AF), Color(0xFFE5E7EB)),
)

val TikTokColor = Color(0xFF25F4EE)
val PinterestColor = Color(0xFFE60023)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp),
)

private val AppShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
)

@Composable
fun MediaGrabTheme(
    themeMode: ThemeMode,
    accentIndex: Int,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val accent = Accents.getOrElse(accentIndex) { Accents[0] }
    val scheme = if (dark) {
        darkColorScheme(
            primary = accent.color,
            onPrimary = Color.White,
            primaryContainer = accent.color.copy(alpha = 0.22f),
            onPrimaryContainer = Color.White,
            secondary = accent.secondary,
            onSecondary = Color(0xFF04141A),
            background = Color(0xFF0E0F1A),
            onBackground = Color(0xFFF1F2F8),
            surface = Color(0xFF151728),
            onSurface = Color(0xFFF1F2F8),
            surfaceVariant = Color(0xFF1D2036),
            onSurfaceVariant = Color(0xFFA9ADC6),
            surfaceContainer = Color(0xFF181A2D),
            surfaceContainerHigh = Color(0xFF202339),
            outline = Color(0xFF3A3E5C),
            outlineVariant = Color(0xFF2A2D47),
            error = Color(0xFFFF6B7A),
        )
    } else {
        lightColorScheme(
            primary = accent.color,
            onPrimary = Color.White,
            primaryContainer = accent.color.copy(alpha = 0.16f),
            onPrimaryContainer = Color(0xFF14142B),
            secondary = accent.secondary,
            background = Color(0xFFF6F6FB),
            onBackground = Color(0xFF14152A),
            surface = Color.White,
            onSurface = Color(0xFF14152A),
            surfaceVariant = Color(0xFFECEDF6),
            onSurfaceVariant = Color(0xFF585C78),
            surfaceContainer = Color(0xFFF0F0F8),
            surfaceContainerHigh = Color(0xFFE8E9F4),
            outline = Color(0xFFB9BCD3),
            outlineVariant = Color(0xFFDADCEB),
            error = Color(0xFFC62839),
        )
    }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
}
