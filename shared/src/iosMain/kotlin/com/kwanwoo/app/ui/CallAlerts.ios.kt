package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.kwanwoo.app.data.IncomingCall
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject

private const val callIdPrefix = "kwanwoo-call-"

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberCallAlerts(): CallAlerts {
    val center = remember { UNUserNotificationCenter.currentNotificationCenter() }
    val delegate = remember {
        object : NSObject(), UNUserNotificationCenterDelegateProtocol {
            override fun userNotificationCenter(
                center: UNUserNotificationCenter,
                willPresentNotification: UNNotification,
                withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
            ) {
                val notification = willPresentNotification.request
                val show = notification.identifier.startsWith(callIdPrefix)
                withCompletionHandler(if (show) UNNotificationPresentationOptionSound or UNNotificationPresentationOptionBanner else 0u)
            }
        }
    }
    DisposableEffect(center) {
        center.delegate = delegate
        onDispose { if (center.delegate === delegate) center.delegate = null }
    }
    return remember(center) {
        object : CallAlerts {
            override fun requestPermission() {
                center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { _, _ -> }
            }

            override fun show(call: IncomingCall) {
                val content = UNMutableNotificationContent()
                val caller = call.senderName?.takeIf(String::isNotBlank) ?: call.senderEmail ?: "채팅방 참여자"
                content.setTitle("수신 음성 통화")
                content.setBody("${caller}님이 음성 통화를 요청했어요")
                content.setSound(UNNotificationSound.defaultSound)
                center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(callIdPrefix + call.callId, content, null)) { }
            }

            override fun dismiss(callId: String) {
                val ids = listOf(callIdPrefix + callId)
                center.removePendingNotificationRequestsWithIdentifiers(ids)
                center.removeDeliveredNotificationsWithIdentifiers(ids)
            }
        }
    }
}
