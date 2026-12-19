package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kwanwoo.app.core.network.serverStorage
import kotlin.uuid.Uuid
import platform.Foundation.NSUserDefaults
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNUserNotificationCenter

@Composable
internal actual fun rememberPushPermission(): (() -> Unit)? = remember {
    {
        UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(
            UNAuthorizationOptionAlert or UNAuthorizationOptionSound or platform.UserNotifications.UNAuthorizationOptionBadge,
        ) { granted, _ ->
            if (granted) requestApnsToken?.invoke()
        }
    }
}

@Composable
internal actual fun rememberPushInstallId(): String = remember {
    val defaults = NSUserDefaults.standardUserDefaults
    val key = serverStorage("study-push-installation")
    defaults.stringForKey(key) ?: Uuid.random().toString().also {
        defaults.setObject(it, key)
    }
}
