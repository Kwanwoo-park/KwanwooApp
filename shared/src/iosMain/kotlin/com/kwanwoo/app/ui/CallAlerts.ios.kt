package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kwanwoo.app.data.IncomingCall
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter

private const val callIdPrefix = "kwanwoo-call-"

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberCallAlerts(): CallAlerts {
    val center = remember { UNUserNotificationCenter.currentNotificationCenter() }
    return remember(center) {
        object : CallAlerts {
            override fun requestPermission() {
                center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { _, _ -> }
            }

            override fun show(call: IncomingCall) {
                val content = UNMutableNotificationContent()
                content.setTitle("수신 ${call.mediaLabel}")
                content.setBody(call.invitationMessage)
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
