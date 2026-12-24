package com.vibrascope.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object VsColors {
    val OledBlack = Color(0xFF07090C)
    val PanelSlate = Color(0xFF11161D)
    val SurfaceElevated = Color(0xFF18202B)
    val BorderHairline = Color(0xFF222D3C)
    val GridLine = Color(0xFF1B2430)

    val Cyan = Color(0xFF00E5FF)
    val CyanDim = Color(0x3300E5FF)
    val Amber = Color(0xFFFFB300)
    val AmberDim = Color(0x33FFB300)
    val Red = Color(0xFFFF3D57)
    val RedDim = Color(0x33FF3D57)
    val Green = Color(0xFF00E676)
    val GreenDim = Color(0x3300E676)

    val TextPrimary = Color(0xFFE8EEF5)
    val TextSecondary = Color(0xFF8C99AA)
    val TextMuted = Color(0xFF566374)
}

object VsText {
    val ReadoutLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 32.sp,
        color = VsColors.TextPrimary,
        fontFeatureSettings = "tnum"
    )

    val ReadoutMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 22.sp,
        color = VsColors.TextPrimary,
        fontFeatureSettings = "tnum"
    )

    val ReadoutSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = VsColors.TextPrimary,
        fontFeatureSettings = "tnum"
    )

    val Label = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = 0.8.sp,
        color = VsColors.TextSecondary
    )

    val Chip = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum"
    )
}

private val VibraScopeColorScheme = darkColorScheme(
    primary = VsColors.Cyan,
    onPrimary = VsColors.OledBlack,
    secondary = VsColors.Amber,
    onSecondary = VsColors.OledBlack,
    error = VsColors.Red,
    onError = VsColors.TextPrimary,
    background = VsColors.OledBlack,
    onBackground = VsColors.TextPrimary,
    surface = VsColors.PanelSlate,
    onSurface = VsColors.TextPrimary,
    surfaceVariant = VsColors.SurfaceElevated,
    onSurfaceVariant = VsColors.TextSecondary,
    outline = VsColors.BorderHairline
)

@Composable
fun VibraScopeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VibraScopeColorScheme,
        content = content
    )
}
