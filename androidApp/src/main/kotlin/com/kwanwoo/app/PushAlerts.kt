package com.kwanwoo.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import com.kwanwoo.app.data.respondAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal object PushAlerts {
    private const val CHANNEL = "study_activity"

    fun show(context: Context, id: Long, category: String, title: String, body: String, badge: Int? = null) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "채팅과 할 일", NotificationManager.IMPORTANCE_HIGH))
            Notification.Builder(context, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val view = Intent(context, MainActivity::class.java).apply {
            action = "com.kwanwoo.app.VIEW.$id"
            putExtra("studyNotificationId", id.toString())
        }
        builder.setContentTitle(title).setContentText(body).setAutoCancel(true)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setNumber(badge?.coerceIn(0, 9999) ?: 0)
            .setCategory(if (category == "STUDY_CHAT") Notification.CATEGORY_MESSAGE else Notification.CATEGORY_REMINDER)
            .setContentIntent(PendingIntent.getActivity(context, 0, view, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        fun action(name: String, label: String) {
            val reply = name == "REPLY"
            val intent = Intent(context, PushActionReceiver::class.java).apply {
                action = name
                data = "kwanwooapp://action/$id".toUri()
            }
            val flags = when {
                !reply -> PendingIntent.FLAG_IMMUTABLE
                Build.VERSION.SDK_INT >= 31 -> PendingIntent.FLAG_MUTABLE
                else -> 0
            }
            val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or flags)
            val item = Notification.Action.Builder(null, label, pending)
            if (reply) item.addRemoteInput(RemoteInput.Builder("text").setLabel("답장 입력").build())
            if (Build.VERSION.SDK_INT >= 31) item.setAuthenticationRequired(true)
            builder.addAction(item.build())
        }
        when (category) {
            "STUDY_CHAT" -> {
                action("REPLY", "답장")
                action("READ", "읽음")
            }
            "STUDY_TODO" -> {
                action("DONE", "완료")
                action("HOUR", "1시간 후")
                action("TOMORROW", "내일로")
            }
        }
        manager.notify(id.toString(), 0, builder.build())
    }
}

class PushActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        val action = intent.action ?: return
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("text")?.toString()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (respondAndroid(context, id, action, reply)) {
                    context.getSystemService(NotificationManager::class.java).cancel(id, 0)
                    if (action !in setOf("REPLY", "READ")) context.sendBroadcast(Intent("com.kwanwoo.app.TODO_CHANGED").setPackage(context.packageName))
                } else PushAlerts.show(context, id.toLong(), "", "처리 결과를 확인해 주세요", "앱에서 알림을 열어 확인하세요.")
            } finally {
                pending.finish()
            }
        }
    }
}
