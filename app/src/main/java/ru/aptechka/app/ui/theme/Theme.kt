package ru.aptechka.app.ui.theme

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
fun AptechkaTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
