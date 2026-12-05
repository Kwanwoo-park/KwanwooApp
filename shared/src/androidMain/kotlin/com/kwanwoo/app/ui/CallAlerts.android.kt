package com.kwanwoo.app.ui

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
import com.kwanwoo.app.data.IncomingCall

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
                val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                if (Build.VERSION.SDK_INT >= 26) {
                    manager.createNotificationChannel(NotificationChannel(callChannel, "수신 음성 통화", NotificationManager.IMPORTANCE_HIGH).apply {
                        setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
                        enableVibration(true)
                        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    })
                }
                val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                val pending = launch?.let {
                    PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                }
                @Suppress("DEPRECATION")
                val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, callChannel)
                else Notification.Builder(context).setSound(sound).setPriority(Notification.PRIORITY_HIGH)
                val caller = call.senderName?.takeIf(String::isNotBlank) ?: call.senderEmail ?: "채팅방 참여자"
                builder.setSmallIcon(android.R.drawable.sym_call_incoming)
                    .setContentTitle("수신 음성 통화")
                    .setContentText("${caller}님이 음성 통화를 요청했어요")
                    .setCategory(Notification.CATEGORY_CALL)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                pending?.let(builder::setContentIntent)
                if (Build.VERSION.SDK_INT >= 26) builder.setTimeoutAfter(32_000)
                manager.notify(call.callId, 1, builder.build())
            }

            override fun dismiss(callId: String) { manager.cancel(callId, 1) }
        }
    }
}
