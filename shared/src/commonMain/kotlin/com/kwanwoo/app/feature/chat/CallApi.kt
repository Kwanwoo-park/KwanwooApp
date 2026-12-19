package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable

@Serializable
class RtcIceServer(val urls: List<String>, val username: String? = null, val credential: String? = null)

@Serializable
private class IceResponse(val iceServers: List<RtcIceServer>)

internal suspend fun KwanwooApi.callIceServers(): List<RtcIceServer> {
    val servers = authorizedGet("/api/chat/audio/ice-servers").body<IceResponse>().iceServers
    if (servers.isEmpty() || servers.any { it.urls.isEmpty() }) throw ApiException("통화 연결 서버를 확인하지 못했습니다.")
    return servers
}

@Serializable
internal data class IncomingCall(
    val callId: String,
    val roomId: String,
    val senderName: String? = null,
    val senderEmail: String? = null,
    val video: Boolean = false,
)

@Serializable
internal data class AudioCallPreference(val enabled: Boolean)

internal suspend fun KwanwooApi.loadIncomingCall(roomId: String? = null): IncomingCall? {
    val response = authorizedRequest("/api/chat/audio/incoming", retryBurst = true) {
        roomId?.let { parameter("roomId", it) }
    }
    return if (response.status == HttpStatusCode.NoContent) null else response.body()
}

internal suspend fun KwanwooApi.rejectIncomingCall(callId: String) {
    require(roomIdentifier.matches(callId))
    authorizedRequest("/api/chat/audio/$callId/reject", HttpMethod.Post)
}

internal suspend fun KwanwooApi.callAlertSetting(): AudioCallPreference =
    authorizedRequest("/api/chat/audio/preference", retryBurst = true).body()

internal suspend fun KwanwooApi.setCallAlerts(enabled: Boolean): AudioCallPreference =
    authorizedRequest("/api/chat/audio/preference", HttpMethod.Patch) { setBody(AudioCallPreference(enabled)) }.body()
