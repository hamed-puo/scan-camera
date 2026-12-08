package com.scancamera.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.scancamera.app.R

/** Brand palette taken from the app icon: night navy, cyan sweep, indigo iris. */
object Brand {
    val Navy = Color(0xFF0B1A33)
    val Deep = Color(0xFF0E2F52)
    val Cyan = Color(0xFF22D3EE)
    val Indigo = Color(0xFF6366F1)
    val Live = Color(0xFFF43F5E)
    val Ok = Color(0xFF22C55E)
    val Warn = Color(0xFFF59E0B)

    val hero = Brush.linearGradient(listOf(Color(0xFF0E2F52), Color(0xFF0A5D80), Color(0xFF3F46C9)))
    val accent = Brush.linearGradient(listOf(Cyan, Indigo))
}

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5EE1F5), onPrimary = Color(0xFF00222B),
    primaryContainer = Color(0xFF0B3E52), onPrimaryContainer = Color(0xFFBDF2FF),
    secondary = Color(0xFFA5A8FF), onSecondary = Color(0xFF14175E),
    secondaryContainer = Color(0xFF2A2E7A), onSecondaryContainer = Color(0xFFE0E0FF),
    tertiary = Color(0xFFFFC266), onTertiary = Color(0xFF412D00),
    tertiaryContainer = Color(0xFF5C4200), onTertiaryContainer = Color(0xFFFFDEA8),
    error = Color(0xFFFF8A9A), errorContainer = Color(0xFF5C1020), onErrorContainer = Color(0xFFFFD9DE),
    background = Color(0xFF0A1120), onBackground = Color(0xFFE4EAF4),
    surface = Color(0xFF0A1120), onSurface = Color(0xFFE4EAF4),
    surfaceVariant = Color(0xFF1C2840), onSurfaceVariant = Color(0xFF9AA8C0),
    surfaceContainerLowest = Color(0xFF070D19), surfaceContainerLow = Color(0xFF0F1829),
    surfaceContainer = Color(0xFF131E33), surfaceContainerHigh = Color(0xFF19263F),
    surfaceContainerHighest = Color(0xFF20304D),
    outline = Color(0xFF3A4A66), outlineVariant = Color(0xFF243350),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF00708F), onPrimary = Color.White,
    primaryContainer = Color(0xFFC9F1FF), onPrimaryContainer = Color(0xFF00202B),
    secondary = Color(0xFF4A4FC9), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE1E0FF), onSecondaryContainer = Color(0xFF14175E),
    tertiary = Color(0xFF8A5A00), tertiaryContainer = Color(0xFFFFE3B5), onTertiaryContainer = Color(0xFF2B1B00),
    background = Color(0xFFF3F6FB), onBackground = Color(0xFF111827),
    surface = Color(0xFFF3F6FB), onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE1E8F2), onSurfaceVariant = Color(0xFF526077),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFBFCFE),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFEDF2F8),
    surfaceContainerHighest = Color(0xFFE4EBF4),
    outline = Color(0xFFB5C0D2), outlineVariant = Color(0xFFDCE3EE),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun ScanCameraTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, shapes = AppShapes, content = content)
}

/** The app icon as an in-app logo (same vector layers as the launcher icon). */
@Composable
fun AppLogo(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.28f))
            .background(Brush.linearGradient(listOf(Brand.Navy, Brand.Deep, Color(0xFF0A6E8F)))),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        // The launcher foreground keeps its art in the middle 66/108; enlarge it to fill the tile.
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(size * 1.45f))
    }
}
