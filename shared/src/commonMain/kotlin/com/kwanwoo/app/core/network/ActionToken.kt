package com.kwanwoo.app.core.network

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.cookie
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.parseServerSetCookieHeader

// Keep tokens out of UI models and logs. Only return the paired cookie to the matching API.
internal class ActionToken(private val name: String, private val value: String, private val token: String) {
    fun applyTo(request: HttpRequestBuilder) {
        request.cookie(name, value)
        request.header("X-XSRF-TOKEN", token)
    }
}

internal fun HttpResponse.actionToken(name: String, token: String): ActionToken {
    val cookie = headers.getAll(HttpHeaders.SetCookie).orEmpty().firstOrNull { it.substringBefore('=').trim() == name }
        ?.let(::parseServerSetCookieHeader)?.value
    if (cookie.isNullOrBlank() || token.isBlank()) throw ApiException("요청 인증 정보를 받지 못했습니다.")
    return ActionToken(name, cookie, token)
}
