package com.kwanwoo.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import java.awt.Frame

internal val LocalWindowsFrame = staticCompositionLocalOf<Frame> { error("Missing Windows frame") }

class WindowsApp {
    internal val backHandlers = mutableListOf<() -> Unit>()

    fun onKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (event.key != Key.Escape && !(event.isAltPressed && event.key == Key.DirectionLeft)) return false
        val handler = backHandlers.lastOrNull() ?: return false
        handler()
        return true
    }

    @Composable
    fun Content(frame: Frame) {
        CompositionLocalProvider(LocalWindowsFrame provides frame, LocalWindowsApp provides this, LocalDesktop provides true) {
            App()
        }
    }
}

internal val LocalWindowsApp = staticCompositionLocalOf<WindowsApp> { error("Missing Windows application") }
