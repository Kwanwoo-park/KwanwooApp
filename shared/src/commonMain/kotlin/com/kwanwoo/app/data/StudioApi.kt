package com.kwanwoo.app.data

import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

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

internal fun focusPath(minutes: Int, kind: String, id: Long): String {
    require(minutes in 5..90 && kind in setOf("TODO", "TASK") && id > 0)
    return "/focus/target?minutes=$minutes&kind=$kind&id=$id"
}
