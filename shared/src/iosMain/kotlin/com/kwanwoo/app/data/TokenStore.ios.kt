package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.liftric.kvault.KVault

private const val ACCESS_TOKEN = "access_token"
private const val REFRESH_TOKEN = "refresh_token"

private class IosTokenStore : TokenStore {
    private val storage = KVault(serviceName = "com.kwanwoo.app")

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
actual fun rememberTokenStore(): TokenStore = remember { IosTokenStore() }
