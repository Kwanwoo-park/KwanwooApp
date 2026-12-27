package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.network.serverStorage
import com.liftric.kvault.KVault
import kotlinx.io.files.Path

private var groupPath: String? = null
private var installed = false
private var widgetReload: () -> Unit = {}

fun configureIosExtensions(path: String?, reload: () -> Unit) {
    groupPath = path?.takeIf { it.trimEnd('/').substringAfterLast('/') == serverStorage("mobile") }
    widgetReload = reload
}

fun setIosWidgetInstalled(value: Boolean) {
    if (installed == value) return
    installed = value
    if (value) todoChanged()
}

internal fun KVault.asSecureVault() = SecureVault(::string, ::set, { deleteObject(it) })

private val iosHost by lazy {
    val vault = KVault(serviceName = serverStorage("com.kwanwoo.app")).asSecureVault()
    MobileHost(VaultTokenStore(vault), groupPath?.let(::Path), widgetInstalled = { installed }) { widgetReload() }
}

@Composable
internal actual fun rememberMobileHost() = iosHost

suspend fun refreshIosWidget() = iosHost.refreshWidget()

suspend fun respondIos(id: String, action: String, text: String?): Boolean =
    iosHost.respondToPush(id, action, text)
