package com.jacktor.audiopanel.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val PowerOff = Color(0xFFE53935)
val PowerOn = Color(0xFF10B981)
val SelectedSurface = Color(0xFF162536)
val IndustrialBackground = Color(0xFF0F1216)
val IndustrialSurface = Color(0xFF181C22)
val IndustrialSurfaceVariant = Color(0xFF222831)
val IndustrialPrimary = Color(0xFF00E5FF)
val IndustrialSecondary = Color(0xFFFF9100)
val IndustrialTertiary = Color(0xFF00E676)
val IndustrialError = Color(0xFFFF1744)
val IndustrialTextPrimary = Color(0xFFE0E6ED)
val IndustrialTextSecondary = Color(0xFF90A4AE)

// Multiplatform font families (JetBrains Mono can be loaded per platform via expect/actual if bundled)
val JetBrainsMono: FontFamily = FontFamily.Monospace
val InterSans: FontFamily = FontFamily.SansSerif

val IndustrialTypography = Typography(
    displayLarge = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 32.sp),
    headlineMedium = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 20.sp),
    titleLarge = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 18.sp),
    titleMedium = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    titleSmall = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 12.sp),
    bodyLarge = TextStyle(fontFamily = InterSans, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodyMedium = TextStyle(fontFamily = InterSans, fontWeight = FontWeight.Normal, fontSize = 12.sp),
    bodySmall = TextStyle(fontFamily = InterSans, fontWeight = FontWeight.Normal, fontSize = 11.sp),
    labelLarge = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 12.sp),
    labelMedium = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium, fontSize = 11.sp),
    labelSmall = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium, fontSize = 10.sp)
)

val IndustrialShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

private val IndustrialDarkColorScheme = darkColorScheme(
    primary = IndustrialPrimary,
    secondary = IndustrialPrimary,
    secondaryContainer = SelectedSurface,
    onSecondaryContainer = IndustrialPrimary,
    tertiary = IndustrialTertiary,
    background = IndustrialBackground,
    surface = IndustrialSurface,
    surfaceVariant = IndustrialSurfaceVariant,
    error = IndustrialError,
    onPrimary = Color.Black,
    onSecondary = Color.Black,
    onBackground = IndustrialTextPrimary,
    onSurface = IndustrialTextPrimary,
    onSurfaceVariant = IndustrialTextSecondary,
    outline = Color(0xFF333D4B),
    outlineVariant = Color(0xFF1F2630)
)

@Composable
fun IndustrialTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = IndustrialDarkColorScheme,
        typography = IndustrialTypography,
        shapes = IndustrialShapes,
        content = content
    )
}
