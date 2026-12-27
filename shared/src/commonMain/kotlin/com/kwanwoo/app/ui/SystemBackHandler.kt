package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.kwanwoo.app.LocalDesktop

@Composable
internal expect fun SystemBackHandler(onBack: () -> Unit)

@Composable
internal fun Modifier.desktopSubmit(enabled: Boolean, submit: () -> Unit): Modifier {
    if (!LocalDesktop.current) return this
    return onPreviewKeyEvent { event ->
        if (event.key != Key.Enter || event.isShiftPressed) return@onPreviewKeyEvent false
        if (enabled && event.type == KeyEventType.KeyDown) submit()
        true
    }
}
