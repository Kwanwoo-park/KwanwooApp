package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import io.ktor.client.call.body
import io.ktor.client.request.header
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
private data class DeviceRegistration(val platform: String, val token: String, val actions: Boolean)

internal suspend fun KwanwooApi.registerPush(installation: String, device: PushToken) {
    if (!supports(MobileFeature.PUSH)) return
    authorizedRequest("/api/mobile/push/devices/$installation", HttpMethod.Put) {
        setBody(DeviceRegistration(device.platform, device.token, MobileFeature.ORGANIZER.key in serverFeatures.value))
    }
}

internal suspend fun KwanwooApi.unregisterPush(installation: String) {
    if (supports(MobileFeature.PUSH)) authorizedRequest("/api/mobile/push/devices/$installation", HttpMethod.Delete)
}

internal suspend fun KwanwooApi.loadNotification(id: Long): RemoteNotification {
    if (!supports(MobileFeature.PUSH)) throw ApiException("알림 목록에서 내용을 확인해 주세요.", 404)
    return authorizedGet("/api/mobile/push/notifications/$id").body()
}

@Serializable
private data class PushAction(val action: String, val text: String?, val key: String)

internal suspend fun MobileHost.respondToPush(id: String, action: String, text: String?): Boolean {
    val number = id.toLongOrNull()?.takeIf { it > 0 } ?: return false
    if (!tokens.hasSession() || action !in setOf("DONE", "HOUR", "TOMORROW", "REPLY", "READ")) return false
    if (action == "REPLY" && (text.isNullOrBlank() || text.length > 255)) return false
    return try {
        val request = PushAction(action, text, kotlin.uuid.Uuid.random().toString())
        kotlinx.coroutines.withTimeoutOrNull(7500) {
            if (!api.supports(MobileFeature.ORGANIZER)) return@withTimeoutOrNull false
            api.authorizedRequest("/api/organizer/notifications/$number", HttpMethod.Post) {
                header("X-Study-Action", "1")
                setBody(request)
            }
            if (action !in setOf("REPLY", "READ")) todoChanged()
            true
        } ?: false
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}
