package com.kwanwoo.app.core.network

import com.kwanwoo.app.data.ErrorResponse
import com.kwanwoo.app.data.parseDenialHeading
import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

class ApiException(
    message: String, val statusCode: Int? = null, val code: String? = null, val retryAfterSeconds: Int? = null,
    val result: Long? = null,
) : Exception(message)

internal fun Exception.retryDelayMillis(default: Long): Long =
    maxOf(default, ((this as? ApiException)?.retryAfterSeconds ?: 0) * 1_000L)

private val languageTag = Regex("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*")

internal fun acceptLanguageValue(languages: List<String>): String? = languages
    .filter(languageTag::matches)
    .filterNot { it.equals("und", ignoreCase = true) }
    .distinctBy { it.lowercase() }
    .take(10)
    .mapIndexed { index, language -> if (index == 0) language else "$language;q=0.${10 - index}" }
    .joinToString(", ")
    .ifEmpty { null }

internal fun isLocalizedDenial(status: Int, contentType: String?, language: String?): Boolean =
    status == HttpStatusCode.Forbidden.value &&
        contentType?.substringBefore(';')?.trim().equals("text/html", ignoreCase = true) &&
        language?.trim()?.let(languageTag::matches) == true

internal fun requestLimitError(status: Int, retryAfter: String?): ApiException? {
    val reason = when (status) {
        429 -> "요청 한도를 초과했습니다."
        503 -> "서버를 일시적으로 이용할 수 없습니다."
        else -> return null
    }
    val seconds = retryAfter?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
    val whenToRetry = if (seconds != null && seconds > 0) "${seconds}초 후" else "잠시 후"
    return ApiException("$reason $whenToRetry 다시 시도해 주세요.", status, retryAfterSeconds = seconds)
}

internal suspend fun HttpResponse.toApiException(): ApiException {
    if (isLocalizedDenial(status.value, headers[HttpHeaders.ContentType], headers[HttpHeaders.ContentLanguage])) {
        val message = parseDenialHeading(bodyAsText()) ?: "서버 접속이 제한되었습니다"
        return ApiException(message, status.value)
    }
    val error = try {
        body<ErrorResponse>()
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        null
    }
    val limit = requestLimitError(status.value, headers[HttpHeaders.RetryAfter])
    val message = error?.message?.takeIf { it.isNotBlank() } ?: limit?.message ?: "서버 요청에 실패했습니다"
    return ApiException(message, status.value, error?.code, limit?.retryAfterSeconds, (error?.result as? JsonPrimitive)?.longOrNull)
}

internal fun HttpStatusCode.isSuccessful(): Boolean = value in 200..299
