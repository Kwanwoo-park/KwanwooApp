package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import io.ktor.http.Url
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

internal data class OAuthCallback(val code: String?)

private val callbackChannel = Channel<OAuthCallback>(Channel.BUFFERED)

internal val oauthCallbacks = callbackChannel.receiveAsFlow()

fun handleOAuthCallback(url: String) {
    parseOAuthCallback(url)?.let(callbackChannel::trySend)
}

internal fun parseOAuthCallback(value: String): OAuthCallback? {
    val url = runCatching { Url(value) }.getOrNull() ?: return null
    if (url.protocol.name != "kwanwooapp" || url.host != "oauth" || url.encodedPath != "/callback") return null
    return OAuthCallback(url.parameters["code"]?.takeIf(String::isNotBlank))
}

@Composable
expect fun rememberExternalUrlOpener(): (String) -> Unit
