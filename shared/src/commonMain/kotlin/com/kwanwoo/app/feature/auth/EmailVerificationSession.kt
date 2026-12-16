package com.kwanwoo.app.feature.auth

import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod

internal class EmailVerificationSession(private val api: KwanwooApi) {
    private var cookie: String? = null

    suspend fun post(path: String, configure: HttpRequestBuilder.() -> Unit): HttpResponse {
        val response = api.publicRequest(path, HttpMethod.Post) {
            cookie?.let { header(HttpHeaders.Cookie, it) }
            configure()
        }
        response.headers.getAll(HttpHeaders.SetCookie)
            ?.firstOrNull { it.startsWith("JSESSIONID=") }
            ?.let { cookie = it.substringBefore(';').takeUnless { value -> value == "JSESSIONID=" } }
        return response
    }
}
