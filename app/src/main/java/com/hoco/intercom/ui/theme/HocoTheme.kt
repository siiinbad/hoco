package com.hoco.intercom.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object HocoColors {
    val BackgroundTop = Color(0xFF0C121C)
    val BackgroundBottom = Color(0xFF101826)

    val GlassFill = Color(0xFF141D2B)
    val GlassFillStrong = Color(0xFF1C2738)
    val GlassFillSubtle = Color(0xFF101723)
    val GlassBorder = Color(0xFF2A3950)
    val GlassBorderSubtle = Color(0xFF1E2A3C)
    val SegmentTrack = Color(0xFF0F1622)
    val DividerSubtle = Color(0xFF223045)

    val TextPrimary = Color(0xFFF5F8FC)
    val TextSecondary = Color(0xFFA8B5C7)
    val TextMuted = Color(0xFF76859B)

    // Brand cyan & semantic status accents
    val AccentMist = Color(0xFF60D5EE)
    val AccentEmerald = Color(0xFF34D399)
    val AccentAmber = Color(0xFFFBBF24)
    val AccentCoral = Color(0xFFF87171)

    val DarkInk = Color(0xFF070C12)
}

private val HocoColorScheme = darkColorScheme(
    primary = HocoColors.AccentMist,
    onPrimary = HocoColors.DarkInk,
    secondary = HocoColors.AccentEmerald,
    onSecondary = HocoColors.DarkInk,
    background = HocoColors.BackgroundTop,
    onBackground = HocoColors.TextPrimary,
    surface = HocoColors.BackgroundBottom,
    onSurface = HocoColors.TextPrimary,
    surfaceVariant = Color(0xFF1C2738),
    onSurfaceVariant = HocoColors.TextSecondary,
    error = HocoColors.AccentCoral,
    onError = HocoColors.DarkInk
)

private val HocoTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.6).sp,
        color = HocoColors.TextPrimary
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
        color = HocoColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        color = HocoColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = HocoColors.TextSecondary
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
        color = HocoColors.TextPrimary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
        color = HocoColors.TextSecondary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.8.sp,
        color = HocoColors.TextMuted
    )
)

@Composable
fun HocoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HocoColorScheme,
        typography = HocoTypography,
        content = content
    )
}
