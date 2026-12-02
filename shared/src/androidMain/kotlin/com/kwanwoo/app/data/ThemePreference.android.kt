package com.kwanwoo.app.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberThemePreference(): ThemePreference {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val preferences = context.getSharedPreferences("kwanwoo_app_settings", Context.MODE_PRIVATE)
        ThemePreference(
            read = { preferences.getString("theme_mode", null) },
            write = { value -> preferences.edit().putString("theme_mode", value).apply() },
        )
    }
}
