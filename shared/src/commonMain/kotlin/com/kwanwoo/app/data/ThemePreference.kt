package com.kwanwoo.app.data

import androidx.compose.runtime.Composable

internal enum class ThemeMode(val label: String) {
    SYSTEM("시스템"), LIGHT("라이트"), DARK("다크");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

internal class ThemePreference(private val read: () -> String?, private val write: (String) -> Unit) {
    fun load(): ThemeMode {
        val saved = read()
        return ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.SYSTEM
    }
    fun save(mode: ThemeMode) = write(mode.name)
}

@Composable
internal expect fun rememberThemePreference(): ThemePreference
