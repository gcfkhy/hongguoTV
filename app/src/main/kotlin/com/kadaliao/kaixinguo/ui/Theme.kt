package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// The desktop palette with higher contrast for text and small controls.
private val light = lightColorScheme(
    primary = Color(0xFFD71946),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD9DF),
    onPrimaryContainer = Color(0xFF600620),
    secondary = Color(0xFF695054),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE1E7),
    onSecondaryContainer = Color(0xFFA71739),
    tertiary = Color(0xFF455B91),
    background = Color(0xFFF5F5F8),
    onBackground = Color(0xFF1C1C24),
    surface = Color(0xFFF5F5F8),
    onSurface = Color(0xFF1C1C24),
    surfaceVariant = Color(0xFFE6E6EC),
    onSurfaceVariant = Color(0xFF55556A),
    surfaceBright = Color(0xFFF5F5F8),
    surfaceDim = Color(0xFFD4D4DC),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F0F4),
    surfaceContainerHigh = Color(0xFFE6E6EC),
    surfaceContainerHighest = Color(0xFFDDDDE6),
    outline = Color(0xFF77778B),
    outlineVariant = Color(0xFFD4D4DC),
)

private val dark = darkColorScheme(
    primary = Color(0xFFFF5975),
    onPrimary = Color(0xFF3B000F),
    primaryContainer = Color(0xFF662235),
    onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = Color(0xFFEAADB9),
    onSecondary = Color(0xFF472830),
    secondaryContainer = Color(0xFF522131),
    onSecondaryContainer = Color(0xFFFFE6EB),
    tertiary = Color(0xFFA6C1FF),
    background = Color(0xFF0E0E12),
    onBackground = Color(0xFFE9E9F0),
    surface = Color(0xFF0E0E12),
    onSurface = Color(0xFFE9E9F0),
    surfaceVariant = Color(0xFF2B2B36),
    onSurfaceVariant = Color(0xFFB5B5C5),
    surfaceBright = Color(0xFF363641),
    surfaceDim = Color(0xFF0E0E12),
    surfaceContainerLowest = Color(0xFF09090E),
    surfaceContainerLow = Color(0xFF15151B),
    surfaceContainer = Color(0xFF1C1C24),
    surfaceContainerHigh = Color(0xFF24242E),
    surfaceContainerHighest = Color(0xFF2E2E3A),
    outline = Color(0xFF9494A5),
    outlineVariant = Color(0xFF2B2B36),
)

/** The player is dark whatever the system's look, around a black video. */
private val player = dark.copy(background = Color.Black, surface = Color(0xFF121212), surfaceContainerLow = Color(0xFF171717))

/**
 * The few corners the app rounds things to: small for an episode's number,
 * medium for posters, cards and bars, and large for Material's own bigger
 * surfaces. Corners come from here rather than numbers here and there.
 */
private val shapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
)

/**
 * On a TV the remote's focus is all the viewer has to go by, seen from
 * across the room: what has it shows a much stronger shade than Material's
 * faint one. Elsewhere focus comes only with a keyboard, and stays as it was.
 */
private val tvRipple = RippleConfiguration(rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.28f, hoveredAlpha = 0.08f, pressedAlpha = 0.16f))

@Composable
private fun Themed(colors: ColorScheme, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, shapes = shapes) {
        if (isTv()) CompositionLocalProvider(LocalRippleConfiguration provides tvRipple, content = content) else content()
    }
}

/** KaixinguoTheme follows the system's light or dark look. */
@Composable
fun KaixinguoTheme(mode: String = "system", content: @Composable () -> Unit) {
    Themed(if (mode == "dark" || (mode == "system" && isSystemInDarkTheme())) dark else light, content)
}

@Composable
fun PlayerTheme(content: @Composable () -> Unit) {
    Themed(player, content)
}
