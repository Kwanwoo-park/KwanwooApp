package com.kwanwoo.app.data

import io.ktor.http.HttpStatusCode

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
