package com.kwanwoo.app.feature.notification

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable

@Serializable
private data class PushOption(val enabled: Boolean)

internal suspend fun KwanwooApi.pushOption(roomId: String?, enabled: Boolean? = null): Boolean {
    if (!supports(MobileFeature.PUSH_OPTIONS)) throw ApiException("현재 서버는 푸시 설정을 지원하지 않습니다.", 404)
    val path = if (roomId == null) "/api/mobile/push/preview" else "/api/mobile/push/rooms/$roomId/mute"
    return try {
        val response = if (enabled == null) authorizedGet(path)
        else authorizedRequest(path, HttpMethod.Put) { setBody(PushOption(enabled)) }
        response.body<PushOption>().enabled
    } catch (error: ApiException) {
        if (roomId == null && error.statusCode == 404) markUnsupported(MobileFeature.PUSH_OPTIONS)
        throw error
    }
}
