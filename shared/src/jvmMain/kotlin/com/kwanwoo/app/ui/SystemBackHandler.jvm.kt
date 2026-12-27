package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.kwanwoo.app.LocalWindowsApp

@Composable
internal actual fun SystemBackHandler(onBack: () -> Unit) {
    val app = LocalWindowsApp.current
    val back by rememberUpdatedState(onBack)
    DisposableEffect(app) {
        val action = { back() }
        app.backHandlers.add(action)
        onDispose { app.backHandlers.remove(action) }
    }
}
