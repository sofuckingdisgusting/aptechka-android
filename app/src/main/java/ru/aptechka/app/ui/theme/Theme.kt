package ru.aptechka.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = AmberPrimary,
    onPrimary = ObsidianInk,
    primaryContainer = AmberPrimary,
    onPrimaryContainer = ObsidianInk,
    secondary = AmberPrimary,
    onSecondary = ObsidianInk,
    secondaryContainer = DarkSurfaceElevated,
    onSecondaryContainer = DarkTextPrimary,
    background = DarkBg,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkOutline,
    error = ErrorDark,
    onError = ObsidianInk
)

private val LightColors = lightColorScheme(
    primary = AmberPrimary,
    onPrimary = ObsidianInk,
    primaryContainer = AmberPrimary,
    onPrimaryContainer = ObsidianInk,
    secondary = ObsidianInk,
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceElevated,
    onSecondaryContainer = LightTextPrimary,
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    outline = LightOutline,
    error = ErrorLight,
    onError = Color.White
)

@Composable
private fun animateColor(target: Color): Color =
    animateColorAsState(targetValue = target, animationSpec = tween(durationMillis = 320), label = "themeColor").value

@Composable
private fun animatedColorScheme(target: ColorScheme): ColorScheme = target.copy(
    primary = animateColor(target.primary),
    onPrimary = animateColor(target.onPrimary),
    primaryContainer = animateColor(target.primaryContainer),
    onPrimaryContainer = animateColor(target.onPrimaryContainer),
    secondary = animateColor(target.secondary),
    onSecondary = animateColor(target.onSecondary),
    secondaryContainer = animateColor(target.secondaryContainer),
    onSecondaryContainer = animateColor(target.onSecondaryContainer),
    background = animateColor(target.background),
    onBackground = animateColor(target.onBackground),
    surface = animateColor(target.surface),
    onSurface = animateColor(target.onSurface),
    surfaceVariant = animateColor(target.surfaceVariant),
    onSurfaceVariant = animateColor(target.onSurfaceVariant),
    outline = animateColor(target.outline),
    error = animateColor(target.error),
    onError = animateColor(target.onError)
)

@Composable
fun AptechkaTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val targetColors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = animatedColorScheme(targetColors),
        content = content
    )
}
