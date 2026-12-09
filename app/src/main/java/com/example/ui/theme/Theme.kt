package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val FibermapsDarkColorScheme = darkColorScheme(
    primary = FiberCyan,
    onPrimary = OnFiberCyan,
    primaryContainer = FiberCyanContainer,
    onPrimaryContainer = FiberCyan,
    secondary = OpticalEmerald,
    onSecondary = Color(0xFF02210E),
    secondaryContainer = OpticalEmeraldContainer,
    onSecondaryContainer = OpticalEmerald,
    tertiary = OpticalPurple,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF331852),
    onTertiaryContainer = Color(0xFFE9D5FF),
    background = SlateNight900,
    onBackground = InkLight,
    surface = SlateNight850,
    onSurface = InkLight,
    surfaceVariant = SlateNight800,
    onSurfaceVariant = InkMuted,
    surfaceContainerLowest = SlateNight950,
    surfaceContainerLow = SlateNight850,
    surfaceContainer = SlateNight800,
    surfaceContainerHigh = SlateNight700,
    surfaceContainerHighest = SlateNight600,
    outline = SlateNight600,
    outlineVariant = SlateNight700,
    error = OpticalCrimson,
    onError = Color.White,
    errorContainer = OpticalCrimsonContainer,
    onErrorContainer = Color(0xFFFCA5A5),
)

private val FibermapsLightColorScheme = lightColorScheme(
    primary = BlueprintPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF4FC),
    onPrimaryContainer = Color(0xFF002A33),
    secondary = Color(0xFF15803D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCFCE7),
    onSecondaryContainer = Color(0xFF052E16),
    tertiary = Color(0xFF7E22CE),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3E8FF),
    onTertiaryContainer = Color(0xFF3B0764),
    background = BlueprintBg,
    onBackground = BlueprintInk,
    surface = BlueprintSurface,
    onSurface = BlueprintInk,
    surfaceVariant = BlueprintSurfaceVar,
    onSurfaceVariant = BlueprintMuted,
    outline = Color(0xFFB5C4D8),
    outlineVariant = Color(0xFFD5DFEC),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

val FibermapsShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun FibermapsTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) FibermapsDarkColorScheme else FibermapsLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = FibermapsShapes,
        content = content
    )
}
