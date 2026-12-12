package com.kwanwoo.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.kwanwoo.app.data.receiveAndroidShare
import com.kwanwoo.app.data.openTodoWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.kwanwoo.app.data.configureAndroidPush
import com.kwanwoo.app.data.handleOAuthCallback
import com.kwanwoo.app.data.onPushOpened
import com.kwanwoo.app.data.registerPushToken

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (FirebaseApp.getApps(applicationContext).isNotEmpty()) {
            configureAndroidPush(::refreshPushToken)
        }
        setContent {
            App()
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (FirebaseApp.getApps(applicationContext).isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        refreshPushToken()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val app = applicationContext
                shareScope.launch {
                    try {
                        receiveAndroidShare(app, intent)
                    } catch (_: Exception) {
                        Toast.makeText(app, "공유한 항목을 가져오지 못했습니다.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            "com.kwanwoo.app.WIDGET.today" -> openTodoWidget("today")
            "com.kwanwoo.app.WIDGET.overdue" -> openTodoWidget("overdue")
            else -> intent.dataString?.let(::handleOAuthCallback)
        }
        intent.getStringExtra("studyNotificationId")?.let(::onPushOpened)
        intent.removeExtra("studyNotificationId")
    }
}

private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

private fun refreshPushToken() {
    FirebaseMessaging.getInstance().token.addOnSuccessListener { registerPushToken("ANDROID", it) }
}
