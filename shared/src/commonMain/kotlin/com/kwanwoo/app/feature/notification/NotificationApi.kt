package com.kwanwoo.app.feature.notification

import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.serverLocalTime
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable

internal enum class NotificationPeriod { DAY, WEEK, MONTH, ALL }

internal enum class NotificationGroup { FAVORITE, CHAT, COMMENT, FOLLOW, REPLY, ADMIN, TRAN, CALL, MEETING, TASK }

internal fun RemoteNotification.isTodoReminder(): Boolean =
    notiGroup == "ADMIN" && url?.let(::secureStudyUrl)?.encodedPath == "/todo"

@Serializable
internal data class NotificationHistoryPage(
    val list: List<RemoteNotification>,
    val hasMore: Boolean,
    val asOf: String,
    val nextBeforeTime: String? = null,
    val nextBeforeId: Long? = null,
    val unreadCounts: List<NotificationGroupCount> = emptyList(),
)

@Serializable
internal data class NotificationGroupCount(val group: String, val count: Long)

@Serializable
internal data class NotificationReadEvent(
    val notificationId: Long? = null,
    val notiGroup: String? = null,
    val url: String? = null,
    val readBefore: String,
) {
    fun covers(notification: RemoteNotification): Boolean {
        if (notificationId != null && notificationId != notification.id) return false
        if (notiGroup != null && (notiGroup != notification.notiGroup || url != notification.url)) return false
        val revision = notification.updateTime ?: notification.registerTime
        if (revision.isBlank()) return true
        val watermark = serverLocalTime(readBefore) ?: return false
        return serverLocalTime(revision)?.let { it <= watermark } == true
    }
}

@Serializable
private data class UnreadNotificationCount(val count: Long)

internal suspend fun KwanwooApi.loadNotifications(
    period: NotificationPeriod,
    group: NotificationGroup?,
    previousPage: NotificationHistoryPage?,
): NotificationHistoryPage = authorizedRequest("/api/notification/history") {
    parameter("period", period.name)
    group?.let { parameter("group", it.name) }
    previousPage?.let {
        parameter("asOf", it.asOf)
        parameter("beforeTime", it.nextBeforeTime)
        parameter("beforeId", it.nextBeforeId)
    }
}.body()

internal suspend fun KwanwooApi.countUnread(): Long =
    authorizedRequest("/api/notification/count/unread", retryBurst = true).body<UnreadNotificationCount>().count

internal suspend fun KwanwooApi.markAllRead() {
    authorizedRequest("/api/notification/mark-all-as-read", HttpMethod.Patch)
}

internal suspend fun KwanwooApi.markNotificationRead(id: Long) {
    authorizedRequest("/api/notification/mark-as-read", HttpMethod.Patch) { parameter("id", id) }
}

internal suspend fun KwanwooApi.deleteNotification(id: Long) {
    authorizedRequest("/api/notification/$id", HttpMethod.Delete)
}
