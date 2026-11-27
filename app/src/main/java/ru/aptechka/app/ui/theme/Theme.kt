package ru.aptechka.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Фирменная палитра в стиле Airbasket (графит + янтарный жёлтый)
val AmberPrimary = Color(0xFFFCD13A)
val AmberPrimaryPressed = Color(0xFFE5BC28)
val ObsidianInk = Color(0xFF181A1F)

// Тёмная тема (основная из референса)
val DarkBg = Color(0xFF16181D)
val DarkSurface = Color(0xFF21242B)
val DarkSurfaceElevated = Color(0xFF2A2E37)
val DarkOutline = Color(0xFF343945)
val DarkTextPrimary = Color(0xFFF5F6F8)
val DarkTextSecondary = Color(0xFF8B91A0)

// Светлая тема (гармонизированный светлый вариант)
val LightBg = Color(0xFFF5F6F8)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceElevated = Color(0xFFECEEF2)
val LightOutline = Color(0xFFDFE2EA)
val LightTextPrimary = Color(0xFF181A1F)
val LightTextSecondary = Color(0xFF6E7485)

// Статусы сроков годности
val WarningLight = Color(0xFFB45309)
val WarningBgLight = Color(0xFFFEF3C7)
val WarningDark = Color(0xFFFCD13A)
val WarningBgDark = Color(0xFF3A3219)

val ErrorLight = Color(0xFFDC2626)
val ErrorBgLight = Color(0xFFFEE2E2)
val ErrorDark = Color(0xFFFF6B6B)
val ErrorBgDark = Color(0xFF3B1F23)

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
