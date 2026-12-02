package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSUserDefaults

@Composable
internal actual fun rememberThemePreference(): ThemePreference = remember {
    val preferences = NSUserDefaults.standardUserDefaults
    ThemePreference(
        read = { preferences.stringForKey("theme_mode") },
        write = { value -> preferences.setObject(value, forKey = "theme_mode") },
    )
}
