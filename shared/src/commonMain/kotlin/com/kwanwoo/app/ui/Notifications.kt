package com.kwanwoo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.NotificationGroup
import com.kwanwoo.app.data.NotificationHistoryPage
import com.kwanwoo.app.data.NotificationPeriod
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.isTodoReminder
import com.kwanwoo.app.data.deleteNotification
import com.kwanwoo.app.data.loadNotificationHistory
import com.kwanwoo.app.data.markAllNotificationsRead
import com.kwanwoo.app.data.markNotificationRead
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun NotificationScreen(
    contentPadding: PaddingValues,
    api: KwanwooApi,
    liveRevision: Int,
    onUnreadChanged: () -> Unit,
    onOpen: (RemoteNotification) -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var period by remember { mutableStateOf(NotificationPeriod.DAY) }
    var group by remember { mutableStateOf<NotificationGroup?>(null) }
    var groupMenu by remember { mutableStateOf(false) }
    var notifications by remember(period, group) { mutableStateOf(emptyList<RemoteNotification>()) }
    var lastPage by remember(period, group) { mutableStateOf<NotificationHistoryPage?>(null) }
    var loading by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<RemoteNotification?>(null) }
    var loadedMore by remember(period, group) { mutableStateOf(false) }
    var refreshAvailable by remember(period, group) { mutableStateOf(false) }
    val latestRevision by rememberUpdatedState(liveRevision)

    suspend fun load(previous: NotificationHistoryPage? = null) {
        loading = true
        error = null
        try {
            val page = api.loadNotificationHistory(period, group, previous)
            notifications = if (previous == null) page.list else (notifications + page.list).distinctBy { it.id }
            lastPage = page
            loadedMore = previous != null
            if (previous == null) refreshAvailable = false
        } catch (exception: Exception) {
            error = exception.requestError("알림을 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }

    fun change(action: suspend () -> Unit) {
        if (changing || loading) return
        changing = true
        error = null
        scope.launch {
            try {
                action()
                onUnreadChanged()
            } catch (exception: Exception) {
                error = exception.requestError("알림을 변경하지 못했습니다", onUnauthorized)
            } finally {
                changing = false
            }
        }
    }

    LaunchedEffect(period, group) {
        var revision = latestRevision
        load()
        snapshotFlow { latestRevision }.collect { incoming ->
            if (incoming != revision) {
                revision = incoming
                snapshotFlow { !loading && !changing }.first { it }
                if (loadedMore) refreshAvailable = true else load()
            }
        }
    }

    fun decrementUnread(notification: RemoteNotification) {
        if (notification.readStatus == "READ") return
        lastPage = lastPage?.let { page ->
            page.copy(unreadCounts = page.unreadCounts.map { count ->
                if (count.group == notification.notiGroup) count.copy(count = (count.count - 1).coerceAtLeast(0)) else count
            })
        }
    }

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        AppHeader("알림", trailing = {
            TextButton(enabled = !changing && !loading, onClick = {
                change {
                    api.markAllNotificationsRead()
                    notifications = notifications.map { it.copy(readStatus = "READ") }
                    lastPage = lastPage?.let { page -> page.copy(unreadCounts = page.unreadCounts.map { it.copy(count = 0) }) }
                }
            }) { Text("모두 읽음") }
        })
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(NotificationPeriod.entries) { option ->
                FilterChip(period == option, { period = option }, enabled = !loading && !changing, label = { Text(option.label()) })
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val counts = lastPage?.unreadCounts.orEmpty().associate { it.group to it.count }
            Box {
                TextButton(enabled = !loading && !changing, onClick = { groupMenu = true }) {
                    Text(group?.let { it.label(counts[it.name]) } ?: "전체 유형")
                }
                DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                    DropdownMenuItem(text = { Text("전체 유형") }, onClick = { groupMenu = false; group = null })
                    NotificationGroup.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label(counts[option.name])) }, onClick = { groupMenu = false; group = option })
                    }
                }
            }
            TextButton(enabled = !loading && !changing, onClick = { scope.launch { load() } }) {
                Text(if (refreshAvailable) "변경사항 새로고침" else "새로고침")
            }
        }
        if (loading || changing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (deleting == null) error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        LazyColumn(Modifier.weight(1f)) {
            if (!loading && error == null && notifications.isEmpty()) item {
                Text("표시할 알림이 없습니다", Modifier.padding(24.dp))
            }
            items(notifications, key = { it.id }) { notification ->
                val read = notification.readStatus == "READ"
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .background(if (read) Color.Transparent else MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                        .clickable(enabled = !changing && !loading) {
                            if (read) onOpen(notification) else change {
                                api.markNotificationRead(notification.id)
                                decrementUnread(notification)
                                notifications = notifications.map {
                                    if (it.id == notification.id) it.copy(readStatus = "READ") else it
                                }
                                onOpen(notification)
                            }
                        }
                        .padding(start = 18.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(notification.title(), fontWeight = if (read) FontWeight.Medium else FontWeight.Bold)
                        Text(notification.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text((notification.updateTime ?: notification.registerTime).replace('T', ' ').take(16), style = MaterialTheme.typography.labelSmall)
                    }
                    IconButton(enabled = !changing && !loading, onClick = { error = null; deleting = notification }) {
                        Icon(Icons.Outlined.DeleteOutline, "알림 삭제")
                    }
                }
                HorizontalDivider()
            }
            val cursor = lastPage?.takeIf { it.hasMore && it.nextBeforeTime != null && it.nextBeforeId != null }
            if (!loading && !changing && cursor != null) item {
                TextButton(onClick = { scope.launch { load(cursor) } }, modifier = Modifier.fillMaxWidth()) { Text("더 보기") }
            }
        }
    }

    deleting?.let { notification ->
        AlertDialog(
            onDismissRequest = { if (!changing) deleting = null },
            title = { Text("알림을 삭제할까요?") },
            text = error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(enabled = !changing, onClick = { deleting = null }) { Text("취소") } },
            confirmButton = { TextButton(enabled = !changing, onClick = {
                change {
                    api.deleteNotification(notification.id)
                    decrementUnread(notification)
                    notifications = notifications.filterNot { it.id == notification.id }
                    deleting = null
                }
            }) { Text("삭제") } },
        )
    }
}

private fun NotificationPeriod.label(): String = when (this) {
    NotificationPeriod.DAY -> "최근 24시간"
    NotificationPeriod.WEEK -> "최근 1주"
    NotificationPeriod.MONTH -> "최근 1개월"
    NotificationPeriod.ALL -> "전체 기간"
}

private fun NotificationGroup.label(): String = when (this) {
    NotificationGroup.FAVORITE -> "좋아요"
    NotificationGroup.CHAT -> "채팅"
    NotificationGroup.COMMENT -> "댓글"
    NotificationGroup.FOLLOW -> "팔로우"
    NotificationGroup.REPLY -> "답글"
    NotificationGroup.ADMIN -> "관리자 알림"
    NotificationGroup.TRAN -> "계좌"
    NotificationGroup.CALL -> "통화"
}

private fun NotificationGroup.label(unread: Long?): String =
    if (unread != null && unread > 0) "${label()} ($unread)" else label()

private fun RemoteNotification.title(): String = if (isTodoReminder()) "할 일 마감"
    else NotificationGroup.entries.firstOrNull { it.name == notiGroup }?.label() ?: "알림"

@Composable
internal fun RealtimeNotificationBanner(notification: RemoteNotification, modifier: Modifier, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(notification.title(), style = MaterialTheme.typography.labelLarge)
                Text(notification.message, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(onClick = onOpen) { Text("보기") }
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "알림 닫기") }
        }
    }
}
