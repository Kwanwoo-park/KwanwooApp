package com.kwanwoo.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.kwanwoo.app.core.network.serverStorage
import java.util.UUID

private var refreshToken: (() -> Unit)? = null

fun configureAndroidPush(requestToken: () -> Unit) {
    refreshToken = requestToken
}

@Composable
internal actual fun rememberPushPermission(): (() -> Unit)? {
    val refresh = refreshToken ?: return null
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) refresh()
    }
    return {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            refresh()
        }
    }
}

@Composable
internal actual fun rememberPushInstallId(): String {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val prefs = context.getSharedPreferences(serverStorage("study_push"), Context.MODE_PRIVATE)
        prefs.getString("installation", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("installation", it).apply()
        }
    }
}
