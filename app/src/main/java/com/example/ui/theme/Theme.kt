package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val Pico3DDarkScheme = darkColorScheme(
    primary = BurnishedCopper,
    onPrimary = ObsidianBackdrop,
    primaryContainer = BurnishedCopperDark,
    onPrimaryContainer = BurnishedCopper,
    secondary = OpticalCyan,
    onSecondary = ObsidianBackdrop,
    secondaryContainer = OpticalCyanDim,
    onSecondaryContainer = OpticalCyan,
    tertiary = IdleEmerald,
    onTertiary = ObsidianBackdrop,
    tertiaryContainer = IdleEmeraldDim,
    onTertiaryContainer = IdleEmerald,
    background = ObsidianBackdrop,
    onBackground = AlabasterText,
    surface = CharcoalSurface,
    onSurface = AlabasterText,
    surfaceVariant = CharcoalElevated,
    onSurfaceVariant = SteelMutedText,
    outline = HairlineSteel
)

@Composable
fun Pico3DTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Pico3DDarkScheme,
        typography = Pico3DTypography,
        content = content
    )
}

@Composable
fun MyApplicationTheme(content: @Composable () -> Unit) {
    Pico3DTheme(content = content)
}
