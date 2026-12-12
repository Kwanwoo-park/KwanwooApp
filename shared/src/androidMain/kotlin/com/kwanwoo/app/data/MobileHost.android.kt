package com.kwanwoo.app.data

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.liftric.kvault.KVault
import kotlinx.io.files.Path

private var instance: MobileHost? = null

@Synchronized
internal fun androidHost(context: Context): MobileHost {
    val app = context.applicationContext
    val widget = ComponentName(app, "com.kwanwoo.app.TodoWidget")
    return instance ?: MobileHost(
        VaultTokenStore(KVault(app, "kwanwoo_app_tokens")), Path(app.noBackupFilesDir.path, "mobile"),
        widgetInstalled = { AppWidgetManager.getInstance(app).getAppWidgetIds(widget).isNotEmpty() },
    ) {
        app.sendBroadcast(Intent("com.kwanwoo.app.TODO_CHANGED").setComponent(widget))
    }.also { instance = it }
}

@Composable
internal actual fun rememberMobileHost() = androidHost(LocalContext.current)

suspend fun refreshAndroidWidget(context: Context) = androidHost(context).refreshWidget()
