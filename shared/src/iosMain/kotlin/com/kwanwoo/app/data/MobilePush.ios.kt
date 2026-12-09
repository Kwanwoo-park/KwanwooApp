package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSUserDefaults
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.uuid.Uuid

@Composable
internal actual fun rememberPushPermission(): (() -> Unit)? = remember {
    {
        UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(
            UNAuthorizationOptionAlert or UNAuthorizationOptionSound,
        ) { granted, _ ->
            if (granted) requestIosPushToken?.invoke()
        }
    }
}

@Composable
internal actual fun rememberPushInstallation(): String = remember {
    val defaults = NSUserDefaults.standardUserDefaults
    defaults.stringForKey("study-push-installation") ?: Uuid.random().toString().also {
        defaults.setObject(it, "study-push-installation")
    }
}
