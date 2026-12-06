package com.kwanwoo.app.data

import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal class MemberWebSession(val token: String, val version: Long)

internal fun gameSessionRenewalDelayMillis(token: String, nowSeconds: Long): Long {
    // The server validates the token. Its expiry is only used to schedule renewal.
    val expires = runCatching {
        val claims = token.substringAfter('.').substringBefore('.')
        val padded = claims.padEnd((claims.length + 3) / 4 * 4, '=')
        val json = Json.parseToJsonElement(Base64.UrlSafe.decode(padded).decodeToString()).jsonObject
        json["exp"]?.jsonPrimitive?.longOrNull
    }.getOrNull() ?: return 60_000L
    return (expires - nowSeconds).coerceIn(0, 86_400).minus(30).coerceAtLeast(5) * 1_000
}
