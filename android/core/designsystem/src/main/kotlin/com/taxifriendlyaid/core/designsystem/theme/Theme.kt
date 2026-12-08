package com.taxifriendlyaid.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.taxifriendlyaid.core.model.ThemeMode

/** Whether [themeMode] resolves to the dark scheme on this device right now. */
@Composable
fun isDarkTheme(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/**
 * The application theme. Every screen is drawn inside it.
 *
 * The brand palette is used on all Android versions. Wallpaper-based dynamic
 * color is deliberately not applied: the app should look the same on every
 * device and keep the contrast the palette was checked for.
 */
@Composable
fun TfaTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isDarkTheme(themeMode)) DarkColors else LightColors,
        typography = TfaTypography,
        shapes = TfaShapes,
        content = content,
    )
}
