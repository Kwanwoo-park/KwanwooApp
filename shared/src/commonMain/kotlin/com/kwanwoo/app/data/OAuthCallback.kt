package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

private val callbackChannel = Channel<String>(Channel.BUFFERED)

internal val oauthCallbacks = callbackChannel.receiveAsFlow()

fun handleOAuthCallback(url: String) {
    callbackChannel.trySend(url)
}

@Composable
expect fun rememberExternalUrlOpener(): (String) -> Unit
