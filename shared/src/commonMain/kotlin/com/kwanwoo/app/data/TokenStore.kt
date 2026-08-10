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

@Composable
expect fun rememberTokenStore(): TokenStore
