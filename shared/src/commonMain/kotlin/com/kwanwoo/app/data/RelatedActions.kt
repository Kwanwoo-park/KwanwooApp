package com.kwanwoo.app.data

import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable

@Serializable
internal data class ChatSearchHit(val id: String, val text: String, val sentAt: String)

internal suspend fun KwanwooApi.searchChat(roomId: String, query: String, from: String, to: String): List<ChatSearchHit> =
    authorizedRequest("/api/chat/messages/search") {
        parameter("roomId", roomId)
        parameter("query", query.trim())
        if (from.isNotBlank()) parameter("from", from)
        if (to.isNotBlank()) parameter("to", to)
    }.body()

@Serializable
internal data class LoginDevice(val id: String, val client: String?, val ipAddress: String?, val lastSeenAt: String?, val current: Boolean)

internal suspend fun KwanwooApi.loginDevices(): List<LoginDevice> = authorizedGet("/api/member/devices").body()

internal suspend fun KwanwooApi.revokeDevice(id: String) {
    require(id.matches(Regex("[0-9a-fA-F-]{36}")))
    authorizedRequest("/api/member/devices/$id", HttpMethod.Delete)
}

@Serializable
private data class PushOption(val enabled: Boolean)

internal suspend fun KwanwooApi.pushOption(path: String, enabled: Boolean? = null): Boolean =
    if (enabled == null) authorizedGet(path).body<PushOption>().enabled
    else authorizedRequest(path, HttpMethod.Put) { setBody(PushOption(enabled)) }.body<PushOption>().enabled
