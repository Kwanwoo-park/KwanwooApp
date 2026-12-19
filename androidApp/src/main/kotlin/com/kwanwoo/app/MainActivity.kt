package com.kwanwoo.app

import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.WindowManager
import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import com.kwanwoo.app.feature.chat.AndroidCallHost
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.kwanwoo.app.core.storage.receiveAndroidShare
import com.kwanwoo.app.data.configureAndroidPush
import com.kwanwoo.app.data.handleOAuthCallback
import com.kwanwoo.app.data.onPushOpened
import com.kwanwoo.app.data.openTodoWidget
import com.kwanwoo.app.data.registerPushToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = getSharedPreferences("device_controls", MODE_PRIVATE)
        val info = packageManager.getPackageInfo(packageName, 0)
        configureDevice("Android " + Build.VERSION.RELEASE + " · 앱 " + info.versionName,
            preferences.getString("lock", "OFF") ?: "OFF", ::authenticate) { mode ->
            preferences.edit { putString("lock", mode) }
        }
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        installShortcuts()
        enableEdgeToEdge()
        if (FirebaseApp.getApps(applicationContext).isNotEmpty()) {
            configureAndroidPush(::refreshPushToken)
        }
        setContent {
            App { dark ->
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private var cancellation: CancellationSignal? = null

    override fun onStart() {
        super.onStart()
        AndroidCallHost.started(this)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        AndroidCallHost.leaving(this)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        AndroidCallHost.pictureChanged(this, isInPictureInPictureMode)
    }

    override fun onStop() {
        AndroidCallHost.stopped(this)
        super.onStop()
        cancellation?.cancel()
        cancellation = null
        backgroundLock()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) releaseDevice()
        super.onDestroy()
    }

    private fun installShortcuts() {
        if (Build.VERSION.SDK_INT < 25) return
        val manager = getSystemService(ShortcutManager::class.java)
        val links = listOf("memo" to "메모 작성", "todo" to "할 일 추가", "write" to "게시글 작성", "chats" to "채팅 목록")
        val shortcuts = links.take(manager.maxShortcutCountPerActivity).map { (id, title) ->
            ShortcutInfo.Builder(this, id).setShortLabel(title)
                .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setIntent(Intent(this, MainActivity::class.java).setAction("study.quick.$id")).build()
        }
        if (manager.dynamicShortcuts.map { it.id }.toSet() != shortcuts.map { it.id }.toSet()) manager.dynamicShortcuts = shortcuts
    }

    @Suppress("DEPRECATION")
    private fun authenticate(request: UnlockRequest) {
        val signal = CancellationSignal()
        cancellation = signal
        fun complete(success: Boolean) {
            if (cancellation !== signal || signal.isCanceled) return
            cancellation = null
            request.complete(success)
        }
        if (Build.VERSION.SDK_INT >= 28) {
            val prompt = BiometricPrompt.Builder(this).setTitle("Kwanwoo 앱 잠금 해제")
                .setNegativeButton("취소", mainExecutor) { _, _ -> complete(false) }.build()
            prompt.authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = complete(true)
                override fun onAuthenticationError(code: Int, error: CharSequence?) = complete(false)
            })
        } else {
            val reader = getSystemService(android.hardware.fingerprint.FingerprintManager::class.java)
            if (reader == null || !reader.hasEnrolledFingerprints()) return complete(false)
            Toast.makeText(this, "등록된 지문으로 인증해 주세요.", Toast.LENGTH_SHORT).show()
            reader.authenticate(null, signal, 0, object : android.hardware.fingerprint.FingerprintManager.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.fingerprint.FingerprintManager.AuthenticationResult?) = complete(true)
                override fun onAuthenticationError(code: Int, error: CharSequence?) = complete(false)
            }, null)
        }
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
            "study.quick.memo", "study.quick.todo", "study.quick.write", "study.quick.chats" -> {
                val quick = intent.action.orEmpty().substringAfterLast('.')
                if (Build.VERSION.SDK_INT >= 25) getSystemService(ShortcutManager::class.java).reportShortcutUsed(quick)
                openShortcut(quick)
            }
            WIDGET_TODAY -> openTodoWidget("today")
            WIDGET_OVERDUE -> openTodoWidget("overdue")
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
