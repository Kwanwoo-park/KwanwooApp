package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

internal data class PushToken(val platform: String, val token: String)

internal val pushToken = MutableStateFlow<PushToken?>(null)
internal val openedPush = MutableStateFlow<Long?>(null)

internal var requestApnsToken: (() -> Unit)? = null
    private set

fun configureIosPush(requestToken: () -> Unit) {
    requestApnsToken = requestToken
}

fun registerPushToken(platform: String, token: String) {
    if (platform in setOf("ANDROID", "IOS") && token.isNotBlank()) {
        pushToken.value = PushToken(platform, token)
    }
}

fun onPushOpened(id: String) {
    id.toLongOrNull()?.takeIf { it > 0 }?.let { openedPush.value = it }
}

@Composable
internal expect fun rememberPushPermission(): (() -> Unit)?

@Composable
internal expect fun rememberPushInstallId(): String

@Serializable
private data class DeviceRegistration(val platform: String, val token: String)

internal suspend fun KwanwooApi.registerPush(installation: String, device: PushToken) {
    if (!supports(MobileFeature.PUSH)) return
    authorizedRequest("/api/mobile/push/devices/$installation", HttpMethod.Put) {
        setBody(DeviceRegistration(device.platform, device.token))
    }
}

internal suspend fun KwanwooApi.unregisterPush(installation: String) {
    if (supports(MobileFeature.PUSH)) authorizedRequest("/api/mobile/push/devices/$installation", HttpMethod.Delete)
}

internal suspend fun KwanwooApi.loadNotification(id: Long): RemoteNotification {
    if (!supports(MobileFeature.PUSH)) throw ApiException("알림 목록에서 내용을 확인해 주세요.", 404)
    return authorizedGet("/api/mobile/push/notifications/$id").body()
}
