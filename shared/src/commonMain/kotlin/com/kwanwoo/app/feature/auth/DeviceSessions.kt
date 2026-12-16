package com.kwanwoo.app.feature.auth

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable

@Serializable
internal data class LoginDevice(val id: String, val client: String?, val ipAddress: String?, val lastSeenAt: String?, val current: Boolean)

internal suspend fun KwanwooApi.loginDevices(): List<LoginDevice> {
    if (!supports(MobileFeature.DEVICES)) throw ApiException("현재 서버에서는 로그인 기기 관리를 사용할 수 없습니다.")
    return try {
        authorizedGet("/api/member/devices").body()
    } catch (error: ApiException) {
        if (error.statusCode == 404) markUnsupported(MobileFeature.DEVICES)
        throw error
    }
}

internal suspend fun KwanwooApi.revokeDevice(id: String) {
    if (!supports(MobileFeature.DEVICES)) throw ApiException("현재 서버에서는 로그인 기기 관리를 사용할 수 없습니다.")
    require(id.matches(Regex("[0-9a-fA-F-]{36}")))
    authorizedRequest("/api/member/devices/$id", HttpMethod.Delete)
}
