package com.kwanwoo.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.kwanwoo.app.data.TODO_CHANGED_ACTION
import com.kwanwoo.app.data.androidWidgetPreview
import com.kwanwoo.app.data.refreshAndroidWidget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val WIDGET_TODAY = "com.kwanwoo.app.WIDGET.today"
internal const val WIDGET_OVERDUE = "com.kwanwoo.app.WIDGET.overdue"

class TodoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000) { refreshAndroidWidget(context) }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == TODO_CHANGED_ACTION) {
            val manager = AppWidgetManager.getInstance(context)
            render(context, manager, manager.getAppWidgetIds(ComponentName(context, TodoWidget::class.java)))
        } else super.onReceive(context, intent)
    }

    private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val dates = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("Asia/Seoul") }
        val snapshot = androidWidgetPreview(context, dates.format(Date()))
        val views = RemoteViews(context.packageName, R.layout.todo_widget)
        fun section(id: Int, action: String, title: String, matches: List<String>) {
            val preview = matches.take(2).joinToString("\n") { it.replace('\n', ' ') }
            views.setTextViewText(id, "$title\n" + preview.ifEmpty { if (snapshot == null) "앱 열기" else "항목 없음" })
            val intent = Intent(context, MainActivity::class.java).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            views.setOnClickPendingIntent(id, PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        section(R.id.due_today, WIDGET_TODAY, context.getString(R.string.widget_today), snapshot?.today.orEmpty())
        section(R.id.overdue, WIDGET_OVERDUE, context.getString(R.string.widget_overdue), snapshot?.overdue.orEmpty())
        views.setTextViewText(R.id.last_update, snapshot?.let {
            "마지막 갱신 " + SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(it.updated))
        } ?: "앱에서 로그인해 주세요")
        manager.updateAppWidget(ids, views)
    }
}
