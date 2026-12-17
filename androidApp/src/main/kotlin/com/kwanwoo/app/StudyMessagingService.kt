package com.kwanwoo.app

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.kwanwoo.app.data.registerPushToken

class StudyMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        registerPushToken("ANDROID", token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val id = data["studyNotificationId"]?.toLongOrNull()?.takeIf { it > 0 } ?: return
        val category = data["category"] ?: return
        PushAlerts.show(this, id, category, data["title"] ?: "알림", data["body"].orEmpty())
    }
}
