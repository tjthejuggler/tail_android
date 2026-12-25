package com.example.tail.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * The app's canvas must always be pure true black (#000000) in dark mode.
 *
 * Dynamic (Material You) palettes are wallpaper-extracted by the OS, and One
 * UI updates have drifted the dynamic DARK scheme's neutrals from black to
 * gray (2026-11 update) — the phone's own theme is trusted for accents only.
 * These neutral slots are therefore pinned after palette resolution, so
 * backgrounds stay true black no matter what the system hands us.
 */
private val TrueBlack = Color(0xFF000000)

private val DarkColorScheme = darkColorScheme(
    primary = Purple80,
    secondary = PurpleGrey80,
    tertiary = Pink80
).copy(background = TrueBlack, surface = TrueBlack)

private val LightColorScheme = lightColorScheme(
    primary = Purple40,
    secondary = PurpleGrey40,
    tertiary = Pink40

    /* Other default colors to override
    background = Color(0xFFFFFBFE),
    surface = Color(0xFFFFFBFE),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.White,
    onBackground = Color(0xFF1C1B1F),
    onSurface = Color(0xFF1C1B1F),
    */
)

/**
 * Neutral "dark steel" container tones for the dark scheme. Material's own
 * containers (AlertDialog sheets, text fields, menus, snackbars) otherwise
 * come out as wallpaper-tinted greys that clash with the hand-built charcoal
 * panels; these line every Material container up with them, so a stock
 * dialog and a custom one sit on the same sheet.
 */
private fun androidx.compose.material3.ColorScheme.withSteelContainers() = copy(
    surfaceContainerLowest = TrueBlack,
    surfaceContainerLow = Color(0xFF0F0F11),
    surfaceContainer = Color(0xFF17171A),
    surfaceContainerHigh = Color(0xFF1E1E21),
    surfaceContainerHighest = Color(0xFF27272B)
)

@Composable
fun TailTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            val scheme =
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (darkTheme) scheme.copy(background = TrueBlack, surface = TrueBlack).withSteelContainers()
            else scheme
        }

        darkTheme -> DarkColorScheme.withSteelContainers()
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}