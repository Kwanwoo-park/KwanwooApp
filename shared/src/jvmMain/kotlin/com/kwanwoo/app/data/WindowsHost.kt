package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.util.UUID

private val preferences by lazy { WindowsVault(windowsDirectory.resolve("preferences.dat")) }

@Composable
internal actual fun rememberMobileHost(): MobileHost = remember {
    val session = WindowsVault(windowsDirectory.resolve("session.dat"))
    MobileHost(VaultTokenStore(session.vault), folder = null, widgetInstalled = { false }) {}
}

@Composable
actual fun rememberTokenStore(): TokenStore = rememberMobileHost().tokens

@Composable
internal actual fun rememberThemeStore() = remember {
    ThemePreference({ preferences.get("theme") }, { preferences.put("theme", it) })
}

@Composable
internal actual fun rememberPushPermission(): (() -> Unit)? = null

@Composable
internal actual fun rememberPushInstallId(): String = remember {
    preferences.get("installId") ?: UUID.randomUUID().toString().also { preferences.put("installId", it) }
}
