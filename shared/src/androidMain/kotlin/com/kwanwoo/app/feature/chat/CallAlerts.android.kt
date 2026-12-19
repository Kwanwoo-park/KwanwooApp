package com.kwanwoo.app.feature.chat

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

private const val callChannel = "incoming_voice"

@Composable
internal actual fun rememberCallAlerts(): CallAlerts {
    val context = LocalContext.current.applicationContext
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return remember(context, launcher) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        fun permitted() = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        object : CallAlerts {
            override fun requestPermission() {
                if (!permitted()) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }

            override fun show(call: IncomingCall) {
                if (!permitted()) return
                showIncoming(context, null, "수신 ${call.mediaLabel}", call.invitationMessage)
            }

            override fun dismiss(callId: String) { manager.cancel(callChannel, 1) }
        }
    }
}

fun showIncomingCallPush(context: Context, id: Long) {
    if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    showIncoming(context, id, "수신 전화", "앱에서 통화를 확인하세요.")
}

private fun showIncoming(context: Context, id: Long?, title: String, body: String) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
    if (Build.VERSION.SDK_INT >= 26) {
        manager.createNotificationChannel(NotificationChannel(callChannel, "수신 통화", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
    }
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (id != null) putExtra("studyNotificationId", id.toString())
    }
    val pending = launch?.let {
        PendingIntent.getActivity(context, if (id == null) 0 else 1, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    @Suppress("DEPRECATION")
    val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, callChannel)
    else Notification.Builder(context).setSound(sound).setPriority(Notification.PRIORITY_HIGH)
    builder.setSmallIcon(android.R.drawable.sym_call_incoming)
        .setContentTitle(title)
        .setContentText(body)
        .setCategory(Notification.CATEGORY_CALL)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
    pending?.let(builder::setContentIntent)
    if (Build.VERSION.SDK_INT >= 26) builder.setTimeoutAfter(30_000)
    manager.notify(callChannel, 1, builder.build())
}
