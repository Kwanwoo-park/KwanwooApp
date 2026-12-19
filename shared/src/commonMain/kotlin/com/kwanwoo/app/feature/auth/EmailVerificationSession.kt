package com.kwanwoo.app.feature.auth

import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.decodeHtml
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.core.network.requestLimitError
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod

internal class EmailVerificationSession(private val api: KwanwooApi) {
    private var cookie: String? = null

    suspend fun registration(step: String, value: String = "") {
        val path = "/member/register/verify"
        val form = Parameters.build {
            when (step) {
                "/send" -> append("email", value.trim())
                "" -> append("code", value.trim())
                "/restart" -> Unit
                else -> error("Invalid signup step")
            }
        }
        val response = api.registrationForm(path + step) {
            cookie?.let { header(HttpHeaders.Cookie, it) }
            setBody(FormDataContent(form))
        }
        storeCookie(response)
        val target = response.headers[HttpHeaders.Location]?.let(::secureStudyUrl)?.encodedPath
        val expected = if (step.isEmpty()) "/member/register" else path
        if (response.status.value in listOf(302, 303) && target == expected && cookie != null) return
        val status = response.status.value
        val error = Regex("""<p[^>]*role="alert"[^>]*>([^<]{1,300})</p>""")
            .find(response.bodyAsText())?.groupValues?.get(1)?.decodeHtml()
        throw ApiException(error ?: requestLimitError(status, response.headers[HttpHeaders.RetryAfter])?.message
            ?: "이메일 인증을 완료하지 못했습니다. 다시 시도해 주세요.", status)
    }

    suspend fun post(path: String, configure: HttpRequestBuilder.() -> Unit): HttpResponse {
        val response = api.publicRequest(path, HttpMethod.Post) {
            cookie?.let { header(HttpHeaders.Cookie, it) }
            configure()
        }
        storeCookie(response)
        return response
    }

    private fun storeCookie(response: HttpResponse) {
        response.headers.getAll(HttpHeaders.SetCookie)
            ?.firstOrNull { it.startsWith("JSESSIONID=") }
            ?.let { cookie = it.substringBefore(';').takeUnless { value -> value == "JSESSIONID=" } }
    }
}
