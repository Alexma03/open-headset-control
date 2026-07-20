package com.example.bosealexcontrol.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

enum class AppThemeMode {
  System,
  Light,
  Dark,
}

private val BoseDarkScheme =
  darkColorScheme(
    primary = VioletLight,
    onPrimary = DarkBackground,
    primaryContainer = VioletContainerDark,
    onPrimaryContainer = DarkText,
    secondary = SuccessDark,
    onSecondary = DarkBackground,
    background = DarkBackground,
    onBackground = DarkText,
    surface = DarkSurface,
    onSurface = DarkText,
    surfaceVariant = DarkSurfaceContainer,
    onSurfaceVariant = DarkMuted,
    outline = DarkOutline,
    error = Danger,
    onError = DarkText,
  )

private val BoseLightScheme =
  lightColorScheme(
    primary = Violet,
    onPrimary = LightSurface,
    primaryContainer = VioletContainer,
    onPrimaryContainer = LightText,
    secondary = Success,
    onSecondary = LightSurface,
    background = LightBackground,
    onBackground = LightText,
    surface = LightSurface,
    onSurface = LightText,
    surfaceVariant = LightSurfaceContainer,
    onSurfaceVariant = LightMuted,
    outline = LightOutline,
    error = Danger,
    onError = LightSurface,
  )

@Composable
fun BoseAlexControlTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = if (darkTheme) BoseDarkScheme else BoseLightScheme,
    typography = Typography,
    content = content,
  )
}
