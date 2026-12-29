package com.kwanwoo.app.feature.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.kwanwoo.app.ui.requestError
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class VerificationWindow(seconds: Long, maximum: Long = 3_600) {
    private val duration = seconds.coerceIn(0, maximum)
    private val began = TimeSource.Monotonic.markNow()
    fun remaining(): Long = (duration - began.elapsedNow().inWholeSeconds).coerceAtLeast(0)
}

@Composable
internal fun countdownSeconds(window: VerificationWindow?): Long {
    var remaining by remember(window) { mutableStateOf(window?.remaining() ?: 0L) }
    LaunchedEffect(window) {
        while (window != null && remaining > 0) {
            delay(250)
            remaining = window.remaining()
        }
    }
    return remaining
}

internal fun verificationTime(remaining: Long): String = "${remaining / 60}:${(remaining % 60).toString().padStart(2, '0')}"

@Composable
internal fun rememberVerificationSteps(onUnauthorized: () -> Unit = {}): VerificationSteps {
    val scope = rememberCoroutineScope()
    val unauthorized by rememberUpdatedState(onUnauthorized)
    return remember(scope) { VerificationSteps(scope) { unauthorized() } }
}

internal class VerificationSteps(
    private val scope: CoroutineScope,
    private val onUnauthorized: () -> Unit,
) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)

    fun submit(fallback: String, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                operation()
            } catch (exception: Exception) {
                error = exception.requestError(fallback, onUnauthorized)
            } finally {
                busy = false
            }
        }
    }
}
