package com.kwanwoo.app.design

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

internal val LocalDarkTheme = staticCompositionLocalOf { false }

internal val LightColors = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF111827),
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = Color(0xFF1E293B),
    background = Color(0xFFF5F7FB),
    onBackground = Color(0xFF202124),
    surface = Color.White,
    surfaceVariant = Color(0xFFF8FAFC),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFEBF0F6),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    onSurface = Color(0xFF202124),
    onSurfaceVariant = Color(0xFF515B69),
    outline = Color(0xFF68758A),
    outlineVariant = Color(0xFFD9DEE7),
    error = Color(0xFFBA2236),
    onError = Color.White,
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFF85BFFF),
    onPrimary = Color(0xFF082F49),
    primaryContainer = Color(0xFF1D4ED8),
    onPrimaryContainer = Color(0xFFEFF6FF),
    secondary = Color(0xFFCBD5E1),
    onSecondary = Color(0xFF1E293B),
    secondaryContainer = Color(0xFF314159),
    onSecondaryContainer = Color(0xFFF1F5F9),
    background = Color(0xFF111827),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF1F2937),
    surfaceVariant = Color(0xFF172033),
    surfaceContainerLowest = Color(0xFF0F172A),
    surfaceContainerLow = Color(0xFF192435),
    surfaceContainer = Color(0xFF1F2937),
    surfaceContainerHigh = Color(0xFF263346),
    surfaceContainerHighest = Color(0xFF2C3A50),
    onSurface = Color(0xFFF3F4F6),
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = Color(0xFF94A3B8),
    outlineVariant = Color(0xFF374151),
    error = Color(0xFFFCA5A5),
    onError = Color(0xFF521624),
)

@Composable
fun KwanwooTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val colors = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalContentColor provides colors.onBackground,
    ) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
