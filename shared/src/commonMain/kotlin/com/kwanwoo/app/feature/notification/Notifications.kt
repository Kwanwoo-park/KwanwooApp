package com.kwanwoo.app.feature.notification

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.ui.requestError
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
    var periodMenu by remember { mutableStateOf(false) }
    var notifications by remember(period, group) { mutableStateOf(emptyList<RemoteNotification>()) }
    var lastPage by remember(period, group) { mutableStateOf<NotificationHistoryPage?>(null) }
    var loading by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var replying by remember { mutableStateOf<RemoteNotification?>(null) }
    var deleting by remember { mutableStateOf<RemoteNotification?>(null) }
    var loadedMore by remember(period, group) { mutableStateOf(false) }
    var refreshAvailable by remember(period, group) { mutableStateOf(false) }
    val latestRevision by rememberUpdatedState(liveRevision)

    suspend fun load(previous: NotificationHistoryPage? = null) {
        loading = true
        error = null
        try {
            val page = api.loadNotifications(period, group, previous)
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

    fun markRead(notification: RemoteNotification) {
        decrementUnread(notification)
        notifications = notifications.map {
            if (it == notification) it.copy(readStatus = "READ") else it
        }
    }

    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(contentPadding).background(colors.surface)) {
        AppHeader("알림", trailing = {
            Button(enabled = !changing && !loading, shape = RoundedCornerShape(6.dp), onClick = {
                change {
                    api.markAllRead()
                    notifications = notifications.map { it.copy(readStatus = "READ") }
                    lastPage = lastPage?.let { page -> page.copy(unreadCounts = page.unreadCounts.map { it.copy(count = 0) }) }
                }
            }) { Text("모두 읽음") }
        })
        NotificationFilters(group, lastPage?.unreadCounts.orEmpty().associate { it.group to it.count }, !loading && !changing) { group = it }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Box {
                TextButton(enabled = !loading && !changing, onClick = { periodMenu = true }) {
                    Text(period.label())
                }
                DropdownMenu(expanded = periodMenu, onDismissRequest = { periodMenu = false }) {
                    NotificationPeriod.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label()) }, onClick = { periodMenu = false; period = option })
                    }
                }
            }
            TextButton(enabled = !loading && !changing, onClick = { scope.launch { load() } }) {
                Text(if (refreshAvailable) "변경사항 새로고침" else "새로고침")
            }
        }
        HorizontalDivider()
        if (loading || changing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (deleting == null) error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!loading && error == null && notifications.isEmpty()) item {
                Text("표시할 알림이 없습니다", Modifier.padding(24.dp))
            }
            items(notifications, key = { it.id }) { notification ->
                val read = notification.readStatus == "READ"
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (read) colors.surfaceVariant else colors.surface,
                    border = BorderStroke(1.dp, colors.outline),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !changing && !loading) {
                            if (notification.requiresTarget || notification.destination() != null) {
                                onOpen(notification)
                            } else if (!read) change {
                                api.markNotificationRead(notification.id)
                                markRead(notification)
                            }
                        }.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(notification.title(), fontWeight = if (read) FontWeight.Medium else FontWeight.Bold)
                            Text(notification.message, color = colors.onSurfaceVariant)
                            Text((notification.updateTime ?: notification.registerTime).replace('T', ' ').take(16), style = MaterialTheme.typography.labelSmall)
                            if (api.chatClient.available && notification.actionableRoom != null) {
                                Row {
                                    TextButton(enabled = !changing && !loading, onClick = {
                                        error = null
                                        replying = notification
                                    }) { Text("답장") }
                                    TextButton(enabled = !changing && !loading, onClick = {
                                        change {
                                            api.handleChatAlert(notification)
                                            markRead(notification)
                                        }
                                    }) { Text("읽음 처리") }
                                }
                            }
                        }
                        IconButton(enabled = !changing && !loading, onClick = { error = null; deleting = notification }) {
                            Icon(Icons.Outlined.DeleteOutline, "알림 삭제")
                        }
                    }
                }
            }
            val cursor = lastPage?.takeIf { it.hasMore && it.nextBeforeTime != null && it.nextBeforeId != null }
            if (!loading && !changing && cursor != null) item {
                TextButton(onClick = { scope.launch { load(cursor) } }, modifier = Modifier.fillMaxWidth()) { Text("더 보기") }
            }
        }
    }

    replying?.let { notification ->
        ChatReplyDialog(
            notification, notification in notifications, changing || loading, error,
            dismiss = { replying = null; error = null },
        ) { text, key ->
            change {
                api.handleChatAlert(notification, text, key)
                markRead(notification)
                replying = null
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

private val notificationFilters = listOf(
    null, NotificationGroup.ADMIN, NotificationGroup.FOLLOW,
    NotificationGroup.FAVORITE, NotificationGroup.TRAN, NotificationGroup.CHAT,
    NotificationGroup.MEETING, NotificationGroup.TASK,
    NotificationGroup.CALL, NotificationGroup.COMMENT, NotificationGroup.REPLY,
).chunked(3)

@Composable
private fun NotificationFilters(
    current: NotificationGroup?,
    unreadCounts: Map<String, Long>,
    enabled: Boolean,
    onSelect: (NotificationGroup?) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        notificationFilters.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { group ->
                    FilterChip(
                        selected = group == current,
                        onClick = { onSelect(group) },
                        label = {
                            Text(group?.label(unreadCounts[group.name]) ?: "전체", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        enabled = enabled,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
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
    NotificationGroup.ADMIN -> "시스템"
    NotificationGroup.TRAN -> "거래"
    NotificationGroup.CALL -> "통화"
    NotificationGroup.MEETING -> "모임"
    NotificationGroup.TASK -> "그룹 할 일"
}

private fun NotificationGroup.label(unread: Long?): String =
    if (unread != null && unread > 0) "${label()} ($unread)" else label()

private fun RemoteNotification.title(): String = if (isTodoReminder()) "할 일 마감"
    else NotificationGroup.entries.firstOrNull { it.name == notiGroup }?.label() ?: "알림"

@Composable
internal fun NotificationBanner(notification: RemoteNotification, modifier: Modifier, onOpen: () -> Unit, onDismiss: () -> Unit) {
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
