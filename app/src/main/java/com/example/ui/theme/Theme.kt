package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val JarvisGoldColorScheme =
  darkColorScheme(
    primary = JarvisColors.GoldPrimary,
    onPrimary = JarvisColors.ObsidianBg,
    secondary = JarvisColors.AmberWarm,
    onSecondary = JarvisColors.ObsidianBg,
    tertiary = JarvisColors.GoldBright,
    background = JarvisColors.ObsidianBg,
    onBackground = JarvisColors.TextPrimary,
    surface = JarvisColors.SurfaceDark,
    onSurface = JarvisColors.TextPrimary,
    surfaceVariant = JarvisColors.SurfaceElevated,
    onSurfaceVariant = JarvisColors.TextSecondary,
    outline = JarvisColors.BorderGold,
  )

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = JarvisGoldColorScheme,
    typography = createAuraTypography(SpaceGroteskFontFamily, PlusJakartaSansFontFamily),
    content = content,
  )
}
