package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.liftric.kvault.KVault

private const val ACCESS_TOKEN = "access_token"
private const val REFRESH_TOKEN = "refresh_token"

private class AndroidTokenStore(context: android.content.Context) : TokenStore {
    private val storage = KVault(context, "kwanwoo_app_tokens")

    override fun accessToken(): String? = storage.string(ACCESS_TOKEN)
    override fun refreshToken(): String? = storage.string(REFRESH_TOKEN)

    override fun save(tokens: AuthTokens) {
        storage.set(ACCESS_TOKEN, tokens.accessToken)
        storage.set(REFRESH_TOKEN, tokens.refreshToken)
    }

    override fun clear() {
        storage.deleteObject(ACCESS_TOKEN)
        storage.deleteObject(REFRESH_TOKEN)
    }
}

@Composable
actual fun rememberTokenStore(): TokenStore {
    val context = LocalContext.current
    return remember(context) { AndroidTokenStore(context.applicationContext) }
}
