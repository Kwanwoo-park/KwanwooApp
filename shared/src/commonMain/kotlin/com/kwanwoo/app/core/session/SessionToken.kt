package com.kwanwoo.app.core.session

import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal class SessionToken(val token: String, val version: Long)

// This claim only controls when the client asks the server to renew the token.
internal fun tokenExpirySeconds(token: String): Long? = runCatching {
    val claims = token.substringAfter('.', "").substringBefore('.')
    val padded = claims.padEnd((claims.length + 3) / 4 * 4, '=')
    val json = Json.parseToJsonElement(Base64.UrlSafe.decode(padded).decodeToString()).jsonObject
    json["exp"]?.jsonPrimitive?.longOrNull
}.getOrNull()

internal fun webRenewalDelayMs(token: String, nowSeconds: Long): Long {
    val expires = tokenExpirySeconds(token) ?: return 60_000L
    return (expires - nowSeconds).coerceIn(0, 86_400).minus(30).coerceAtLeast(5) * 1_000
}
