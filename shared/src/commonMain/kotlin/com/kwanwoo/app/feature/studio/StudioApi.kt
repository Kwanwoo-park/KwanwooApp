package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.*

internal suspend fun KwanwooApi.studio(path: String, verb: String = "GET", data: JsonElement? = null): JsonElement {
    val response = authorizedRequest("/api/studio$path", HttpMethod.parse(verb)) {
        header("X-Study-Client", "native")
        if (data != null) {
            contentType(ContentType.Application.Json)
            setBody(data.toString())
        }
    }
    val body = response.bodyAsText()
    return if (body.isBlank()) JsonNull else Json.parseToJsonElement(body)
}

internal fun JsonObject.str(field: String) = (this[field] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.flag(field: String) = str(field) == "true"
internal fun JsonObject.num(field: String) = str(field).toLongOrNull() ?: 0L
internal fun JsonObject.list(field: String) = (this[field] as? JsonArray).orEmpty().map { it.jsonObject }
internal fun String.encoded() = encodeURLParameter()
internal fun String.shortDate() = take(16).replace("T", " ")
