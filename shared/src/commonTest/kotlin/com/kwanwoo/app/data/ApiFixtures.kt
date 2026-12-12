package com.kwanwoo.app.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf

internal val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

internal fun MockEngine.testApi(tokens: TokenStore = MemoryTokens()) = KwanwooApi(tokens, HttpClient(this))

internal class MemoryTokens(
    private var access: String? = "test-access",
    private var refresh: String? = "test-refresh",
) : TokenStore {
    override fun accessToken() = access
    override fun refreshToken() = refresh

    override fun save(tokens: AuthTokens) {
        access = tokens.accessToken
        refresh = tokens.refreshToken
    }

    override fun clear() {
        access = null
        refresh = null
    }
}
