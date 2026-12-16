package com.kwanwoo.app.core.network

import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Url

internal suspend inline fun <reified T> KwanwooApi.mobileRead(
    feature: MobileFeature,
    path: String,
    parameters: Map<String, String> = emptyMap(),
): T? {
    if (!supports(feature)) return null
    return try {
        authorizedGet(path, parameters).body<T>()
    } catch (exception: ApiException) {
        if (exception.statusCode != 404) throw exception
        markUnsupported(feature)
        null
    }
}

internal suspend fun KwanwooApi.loadMemberPage(path: String, configure: HttpRequestBuilder.() -> Unit = {}): HttpResponse {
    suspend fun request() = readMemberPage(path) {
        accept(ContentType.Text.Html)
        configure()
    }
    val response = request()
    // The HTML routes redirect an expired access token to login. The mobile account endpoint can rotate it.
    if (response.secureRedirect()?.encodedPath == "/member/login") {
        me()
        return request()
    }
    return response
}

internal fun HttpResponse.secureRedirect(): Url? = headers[HttpHeaders.Location]
    ?.takeIf { status.value in 300..399 }?.let(::secureStudyUrl)
