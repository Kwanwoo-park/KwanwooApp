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
