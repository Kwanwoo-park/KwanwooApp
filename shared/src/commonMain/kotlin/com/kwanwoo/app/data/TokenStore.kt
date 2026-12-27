package com.kwanwoo.app.data

import androidx.compose.runtime.Composable

data class AuthTokens(val accessToken: String, val refreshToken: String)

interface TokenStore {
    fun accessToken(): String?
    fun refreshToken(): String?
    fun save(tokens: AuthTokens)
    fun clear()

    fun hasSession(): Boolean = !refreshToken().isNullOrBlank()
}

internal class SecureVault(
    val string: (String) -> String?,
    val set: (String, String) -> Boolean,
    val deleteObject: (String) -> Unit,
    val update: (Map<String, String?>) -> Unit = { changes ->
        for ((key, value) in changes) {
            if (value == null) deleteObject(key) else set(key, value)
        }
    },
)

internal class VaultTokenStore(private val vault: SecureVault) : TokenStore {
    val offline by lazy { OfflineLibrary(vault) }
    override fun accessToken(): String? = vault.string(ACCESS_TOKEN)
    override fun refreshToken(): String? = vault.string(REFRESH_TOKEN)

    override fun save(tokens: AuthTokens) {
        vault.update(mapOf(ACCESS_TOKEN to tokens.accessToken, REFRESH_TOKEN to tokens.refreshToken))
    }

    override fun clear() {
        offline.clear()
        vault.update(mapOf(ACCESS_TOKEN to null, REFRESH_TOKEN to null))
    }

    private companion object {
        const val ACCESS_TOKEN = "access_token"
        const val REFRESH_TOKEN = "refresh_token"
    }
}

@Composable
expect fun rememberTokenStore(): TokenStore
