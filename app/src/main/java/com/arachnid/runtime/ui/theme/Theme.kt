package com.arachnid.runtime.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val ArachnidColorScheme = darkColorScheme(
    primary = ArachnidViolet,
    onPrimary = ArachnidBackground,
    primaryContainer = ArachnidSurfaceHigh,
    onPrimaryContainer = ArachnidText,
    secondary = ArachnidCyan,
    onSecondary = ArachnidBackground,
    background = ArachnidBackground,
    onBackground = ArachnidText,
    surface = ArachnidSurface,
    onSurface = ArachnidText,
    surfaceVariant = ArachnidSurfaceHigh,
    onSurfaceVariant = ArachnidTextMuted,
    outline = ArachnidOutline,
    error = ArachnidError,
)

private val ArachnidTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        letterSpacing = 0.2.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
    ),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        letterSpacing = 0.4.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        letterSpacing = 0.5.sp,
    ),
)

@Composable
fun ArachnidTheme(content: @Composable () -> Unit) {
    // The interface is always dark: it mirrors a desktop compatibility tool and
    // the colour values in the brief are defined against a dark background.
    MaterialTheme(colorScheme = ArachnidColorScheme, typography = ArachnidTypography, content = content)
}
