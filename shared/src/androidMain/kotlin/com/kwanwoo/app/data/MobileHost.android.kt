package com.kwanwoo.app.data

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.kwanwoo.app.core.network.serverStorage
import com.liftric.kvault.KVault
import kotlinx.io.files.Path

const val TODO_CHANGED_ACTION = "com.kwanwoo.app.TODO_CHANGED"

private val Context.mobileFolder get() = Path(noBackupFilesDir.path, serverStorage("mobile"))

fun androidWidgetPreview(context: Context, today: String): WidgetPreview? =
    widgetPreview(context.mobileFolder, today)

private var instance: MobileHost? = null

internal fun KVault.asSecureVault() = SecureVault(::string, ::set, { deleteObject(it) })

@Synchronized
internal fun androidHost(context: Context): MobileHost {
    val app = context.applicationContext
    val widget = ComponentName(app, "com.kwanwoo.app.TodoWidget")
    return instance ?: MobileHost(
        VaultTokenStore(KVault(app, serverStorage("kwanwoo_app_tokens")).asSecureVault()), app.mobileFolder,
        widgetInstalled = { AppWidgetManager.getInstance(app).getAppWidgetIds(widget).isNotEmpty() },
    ) {
        app.sendBroadcast(Intent(TODO_CHANGED_ACTION).setComponent(widget))
    }.also { instance = it }
}

@Composable
internal actual fun rememberMobileHost() = androidHost(LocalContext.current)

suspend fun refreshAndroidWidget(context: Context) = androidHost(context).refreshWidget()

suspend fun respondAndroid(context: Context, id: String, action: String, text: String?): Boolean =
    androidHost(context).respondToPush(id, action, text)
