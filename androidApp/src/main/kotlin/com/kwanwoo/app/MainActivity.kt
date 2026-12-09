package com.kwanwoo.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.kwanwoo.app.data.configureAndroidPush
import com.kwanwoo.app.data.handleOAuthCallback
import com.kwanwoo.app.data.openPushNotification
import com.kwanwoo.app.data.registerPushToken

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (FirebaseApp.getApps(applicationContext).isNotEmpty()) {
            configureAndroidPush {
                FirebaseMessaging.getInstance().token.addOnSuccessListener { registerPushToken("ANDROID", it) }
            }
        }
        setContent {
            App()
        }
        handleInboundIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleInboundIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (FirebaseApp.getApps(applicationContext).isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        FirebaseMessaging.getInstance().token.addOnSuccessListener { registerPushToken("ANDROID", it) }
    }

    private fun handleInboundIntent(intent: Intent?) {
        intent?.dataString?.let(::handleOAuthCallback)
        intent?.getStringExtra("studyNotificationId")?.let(::openPushNotification)
        intent?.removeExtra("studyNotificationId")
    }
}
