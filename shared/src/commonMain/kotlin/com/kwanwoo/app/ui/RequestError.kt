package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.network.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal fun Exception.requestError(fallback: String, onUnauthorized: () -> Unit): String {
    if (this is CancellationException) throw this
    if (this is ApiException) {
        if (statusCode == 401) onUnauthorized()
        return message ?: fallback
    }
    return fallback
}

@Composable
internal fun canRetryRequest(error: ApiException?): Boolean {
    val seconds = error?.retryAfterSeconds ?: 0
    var ready by remember(error) { mutableStateOf(seconds == 0) }
    LaunchedEffect(error) {
        if (seconds > 0) {
            delay(seconds * 1_000L)
            ready = true
        }
    }
    return ready
}
