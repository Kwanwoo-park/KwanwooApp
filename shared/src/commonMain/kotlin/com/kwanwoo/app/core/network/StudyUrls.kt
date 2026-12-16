package com.kwanwoo.app.core.network

import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.SERVER_ENVIRONMENT
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.takeFrom

internal val studyHost = Url(KwanwooApi.BASE_URL).host

// Preserve production keys across upgrades. Test accounts may have the same numeric IDs as real users.
internal fun serverStorage(name: String): String =
    if (SERVER_ENVIRONMENT == "production") name else "$name-$SERVER_ENVIRONMENT-$studyHost"

internal fun studyUrl(value: String): Url? {
    if (!value.startsWith("https://", ignoreCase = true)) return null
    return runCatching { Url(value) }.getOrNull()?.takeIf {
        it.host.equals(studyHost, ignoreCase = true) && it.port == 443 &&
            it.user == null && it.password == null &&
            it.encodedPath.split('/').none { segment -> segment == ".." || segment == "." }
    }
}

internal fun secureStudyUrl(value: String): Url? {
    val address = if (value.startsWith('/') && !value.startsWith("//")) KwanwooApi.BASE_URL + value else value
    studyUrl(address)?.let { return it }
    if (!address.startsWith("http://", ignoreCase = true)) return null
    val redirect = runCatching { Url(address) }.getOrNull() ?: return null
    if (redirect.port != 80 || redirect.user != null || redirect.password != null ||
        !redirect.host.equals(studyHost, ignoreCase = true)
    ) return null
    return studyUrl(URLBuilder(redirect).apply {
        protocol = URLProtocol.HTTPS
        port = 443
    }.buildString())
}

internal fun safeHttpLink(value: String): String? {
    val input = value.trim()
    if (!input.startsWith("https://", ignoreCase = true) && !input.startsWith("http://", ignoreCase = true)) return null
    val parsed = runCatching { Url(input) }.getOrNull() ?: return null
    return input.takeIf { parsed.host.isNotBlank() && parsed.user == null && parsed.protocol in setOf(URLProtocol.HTTP, URLProtocol.HTTPS) }
}

internal const val COLLECTION_PAGE_PATH = "/collection"

internal fun collectionLink(value: String): String? {
    val address = value.trim()
    if (address.isEmpty() || address.any { it.isISOControl() || it == '\\' }) return null
    val resolved = runCatching {
        URLBuilder(KwanwooApi.BASE_URL + COLLECTION_PAGE_PATH).takeFrom(address).buildString()
    }.getOrNull() ?: return null
    return safeHttpLink(resolved)
}

private const val LEGACY_PROFILE_PHOTO = "KakaoTalk_Photo_2023-04-14-21-36-15.jpeg"

internal fun String.profileImageUrl(): String {
    val url = trim().absoluteServerUrl()
    return if (url == "${KwanwooApi.BASE_URL}/$LEGACY_PROFILE_PHOTO") {
        "${KwanwooApi.BASE_URL}/img/$LEGACY_PROFILE_PHOTO"
    } else {
        url
    }
}

private const val COOKIE_ATTRIBUTES = "Path=/; Secure; HttpOnly; SameSite=Strict"

internal fun studyAccessCookie(token: String): String = "access_token=$token; $COOKIE_ATTRIBUTES"

internal fun expiredStudyCookie(name: String): String = "$name=; $COOKIE_ATTRIBUTES; Max-Age=0"

internal fun String.absoluteServerUrl(): String = when {
    isBlank() -> ""
    startsWith("http://") || startsWith("https://") -> this
    startsWith('/') -> KwanwooApi.BASE_URL + this
    else -> "${KwanwooApi.BASE_URL}/$this"
}
