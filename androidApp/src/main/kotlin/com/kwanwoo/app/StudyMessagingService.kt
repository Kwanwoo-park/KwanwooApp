package com.kwanwoo.app

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.kwanwoo.app.data.registerPushToken
import com.kwanwoo.app.feature.chat.AndroidCallHost
import com.kwanwoo.app.feature.chat.showIncomingCallPush

class StudyMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        registerPushToken("ANDROID", token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val id = data["studyNotificationId"]?.toLongOrNull()?.takeIf { it > 0 } ?: return
        val category = data["category"] ?: return
        if (category == "STUDY_CALL") {
            if (!AndroidCallHost.visible) showIncomingCallPush(this, id)
            return
        }
        PushAlerts.show(this, id, category, data["title"] ?: "알림", data["body"].orEmpty(), data["badge"]?.toIntOrNull())
    }
}
