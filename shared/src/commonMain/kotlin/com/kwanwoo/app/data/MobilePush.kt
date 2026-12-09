package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

internal data class PushToken(val platform: String, val token: String)

internal val pushToken = MutableStateFlow<PushToken?>(null)
internal val openedPush = MutableStateFlow<Long?>(null)

internal var requestIosPushToken: (() -> Unit)? = null
    private set

fun configureIosPush(requestToken: () -> Unit) {
    requestIosPushToken = requestToken
}

fun registerPushToken(platform: String, token: String) {
    if (platform in setOf("ANDROID", "IOS") && token.isNotBlank()) {
        pushToken.value = PushToken(platform, token)
    }
}

fun openPushNotification(id: String) {
    id.toLongOrNull()?.takeIf { it > 0 }?.let { openedPush.value = it }
}

@Composable
internal expect fun rememberPushPermission(): (() -> Unit)?

@Composable
internal expect fun rememberPushInstallation(): String

@Serializable
private data class DeviceRegistration(val platform: String, val token: String)

internal suspend fun KwanwooApi.registerPush(installation: String, device: PushToken) {
    authorizedRequest("/api/mobile/push/devices/$installation", HttpMethod.Put) {
        setBody(DeviceRegistration(device.platform, device.token))
    }
}

internal suspend fun KwanwooApi.unregisterPush(installation: String) {
    authorizedRequest("/api/mobile/push/devices/$installation", HttpMethod.Delete)
}

internal suspend fun KwanwooApi.readPushNotification(id: Long): RemoteNotification =
    authorizedGet("/api/mobile/push/notifications/$id").body()
