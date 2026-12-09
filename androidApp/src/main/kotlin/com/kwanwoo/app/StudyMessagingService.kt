package com.kwanwoo.app

import com.google.firebase.messaging.FirebaseMessagingService
import com.kwanwoo.app.data.registerPushToken

class StudyMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        registerPushToken("ANDROID", token)
    }
}
