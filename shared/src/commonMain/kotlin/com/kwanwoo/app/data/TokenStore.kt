package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import com.liftric.kvault.KVault

data class AuthTokens(val accessToken: String, val refreshToken: String)

interface TokenStore {
    fun accessToken(): String?
    fun refreshToken(): String?
    fun save(tokens: AuthTokens)
    fun clear()

    fun hasSession(): Boolean = !refreshToken().isNullOrBlank()
}

internal class VaultTokenStore(private val vault: KVault) : TokenStore {
    val offline by lazy { OfflineLibrary(vault) }
    override fun accessToken(): String? = vault.string(ACCESS_TOKEN)
    override fun refreshToken(): String? = vault.string(REFRESH_TOKEN)

    override fun save(tokens: AuthTokens) {
        vault.set(ACCESS_TOKEN, tokens.accessToken)
        vault.set(REFRESH_TOKEN, tokens.refreshToken)
    }

    override fun clear() {
        offline.clear()
        vault.deleteObject(ACCESS_TOKEN)
        vault.deleteObject(REFRESH_TOKEN)
    }

    private companion object {
        const val ACCESS_TOKEN = "access_token"
        const val REFRESH_TOKEN = "refresh_token"
    }
}

@Composable
expect fun rememberTokenStore(): TokenStore
