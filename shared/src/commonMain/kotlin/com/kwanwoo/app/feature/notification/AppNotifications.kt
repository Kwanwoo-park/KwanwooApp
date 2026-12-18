package com.kwanwoo.app.feature.notification

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.feature.chat.CallAlerts
import com.kwanwoo.app.feature.chat.IncomingCall
import com.kwanwoo.app.feature.chat.RECONNECT_DELAY_MS
import com.kwanwoo.app.feature.chat.loadIncomingCall
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class AppNotifications(private val api: KwanwooApi) {
    var unreadCount by mutableIntStateOf(0)
        private set
    var listRevision by mutableIntStateOf(0)
        private set
    var callRevision by mutableIntStateOf(0)
        private set
    var incomingCall by mutableStateOf<IncomingCall?>(null)
        private set
    var banner by mutableStateOf<RemoteNotification?>(null)
        private set
    private var dismissedCallId: String? = null

    fun dismissCall(callId: String) {
        dismissedCallId = callId
        if (incomingCall?.callId == callId) incomingCall = null
    }

    fun dismissBanner(notification: RemoteNotification) {
        if (banner === notification) banner = null
    }

    suspend fun markOpened(id: Long, onUnauthorized: () -> Unit) {
        api.markNotificationRead(id)
        listRevision++
        refreshUnread(onUnauthorized)
    }

    suspend fun refreshUnread(onUnauthorized: () -> Unit) {
        try {
            readUnreadCount()
        } catch (exception: Exception) {
            exception.requestError("읽지 않은 알림을 확인하지 못했습니다", onUnauthorized)
        }
    }

    private suspend fun readUnreadCount() {
        val count = api.countUnread()
        unreadCount = count.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }

    suspend fun pollIncomingCalls(foreground: Boolean, onUnauthorized: () -> Unit) {
        do {
            var wait = 8_000L
            try {
                incomingCall = api.loadIncomingCall()?.takeUnless { it.callId == dismissedCallId }
            } catch (exception: Exception) {
                exception.requestError("수신 통화를 확인하지 못했습니다", onUnauthorized)
                if (exception is ApiException && exception.statusCode in setOf(401, 403, 404)) return
                wait = exception.retryDelayMillis(wait)
            }
            if (foreground) delay(wait)
        } while (foreground)
    }

    suspend fun listen(isForeground: () -> Boolean, onUnauthorized: () -> Unit) = coroutineScope {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val seen = linkedMapOf<Long, String?>()
        val refresh = launch {
            for (change in changes) {
                delay(300)
                refreshUnread(onUnauthorized)
                listRevision++
            }
        }
        var backoff = RECONNECT_DELAY_MS
        try {
            while (true) {
                try {
                    readUnreadCount()
                    api.watchNotifications(
                        onNotification = { event ->
                            if (event.notiGroup == "CALL") callRevision++
                            val revision = event.updateTime ?: event.registerTime
                            val alreadySeen = seen.containsKey(event.id) && seen[event.id] == revision
                            if (!alreadySeen) {
                                seen[event.id] = revision
                                if (seen.size > 100) seen.remove(seen.keys.first())
                                if (isForeground() && event.readStatus == "UNREAD" && event.notiGroup != "CALL") {
                                    banner = event
                                }
                            }
                        },
                        onRead = { event ->
                            if (banner?.let(event::covers) == true) banner = null
                            if (event.notiGroup == "CALL") callRevision++
                        },
                        onChanged = {
                            backoff = RECONNECT_DELAY_MS
                            changes.trySend(Unit)
                        },
                    )
                } catch (exception: Exception) {
                    exception.requestError("실시간 알림에 연결하지 못했습니다", onUnauthorized)
                    if (exception is ApiException && exception.statusCode in setOf(401, 403)) break
                    backoff = exception.retryDelayMillis(backoff)
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        } finally {
            changes.close()
            refresh.cancel()
        }
    }
}

@Composable
internal fun rememberNotifications(
    api: KwanwooApi,
    loggedIn: Boolean,
    foreground: Boolean,
    callInProgress: Boolean,
    callAlerts: CallAlerts,
    onUnauthorized: () -> Unit,
): AppNotifications {
    val state = remember(api, loggedIn) { AppNotifications(api) }
    val currentForeground by rememberUpdatedState(foreground)
    val unauthorized by rememberUpdatedState(onUnauthorized)

    LaunchedEffect(state) {
        if (loggedIn) state.listen({ currentForeground }, { unauthorized() })
    }
    LaunchedEffect(state, foreground, callInProgress, state.callRevision) {
        if (loggedIn && !callInProgress) state.pollIncomingCalls(foreground) { unauthorized() }
    }
    val call = state.incomingCall
    DisposableEffect(state, callAlerts, call?.callId) {
        if (loggedIn && call != null) callAlerts.show(call)
        onDispose { call?.let { callAlerts.dismiss(it.callId) } }
    }
    val banner = state.banner
    LaunchedEffect(state, banner) {
        if (banner != null) {
            delay(5_000)
            state.dismissBanner(banner)
        }
    }
    return state
}

internal sealed interface NotificationDestination {
    data object Followers : NotificationDestination
    data object TodoReminder : NotificationDestination
    data class Post(val id: Long, val showComments: Boolean, val commentId: Long? = null, val replyId: Long? = null) : NotificationDestination
    data class Todo(val id: Long) : NotificationDestination
    data class Collaboration(val room: String, val target: String) : NotificationDestination
    data class Chat(val roomId: String, val messageId: String? = null) : NotificationDestination
    data class Account(val number: String) : NotificationDestination
    data class Admin(val path: String) : NotificationDestination
}

private val roomIdPattern = Regex("[a-zA-Z0-9_-]{1,128}")

internal val RemoteNotification.requiresTarget: Boolean
    get() = when (notiGroup) {
        "CHAT", "CALL", "MEETING", "TASK", "FAVORITE", "COMMENT", "REPLY", "TRAN" -> true
        else -> false
    }

internal fun RemoteNotification.destination(): NotificationDestination? {
    if (notiGroup == "FOLLOW") return NotificationDestination.Followers
    val target = url ?: return null
    return when (notiGroup) {
        "FAVORITE", "COMMENT", "REPLY" -> {
            val postId = target.toLongOrNull() ?: secureStudyUrl(target)
                ?.takeIf { it.encodedPath in setOf("/board/view", "/comment") }
                ?.parameters?.get("id")?.toLongOrNull()
            postId?.takeIf { it > 0 }?.let { NotificationDestination.Post(it, notiGroup != "FAVORITE",
                commentId?.takeIf { id -> id > 0 && notiGroup != "FAVORITE" },
                replyId?.takeIf { id -> id > 0 && notiGroup == "REPLY" && commentId != null }) }
        }
        "MEETING", "TASK" -> {
            val id = targetId?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            if (!roomIdPattern.matches(target)) return null
            NotificationDestination.Collaboration(target, "$notiGroup/$id")
        }
        "CHAT", "CALL" -> {
            val roomId = target.takeIf(roomIdPattern::matches)
                ?: secureStudyUrl(target)?.takeIf { it.encodedPath == "/chat/chatRoom" }?.parameters?.get("roomId")
            roomId?.takeIf(roomIdPattern::matches)?.let { NotificationDestination.Chat(it, targetId?.takeIf(roomIdPattern::matches)) }
        }
        "TRAN" -> target.takeIf(String::isNotBlank)?.let { NotificationDestination.Account(it) }
        "ADMIN" -> {
            if (isTodoReminder()) return targetId?.toLongOrNull()?.takeIf { it > 0 }?.let { NotificationDestination.Todo(it) }
                ?: NotificationDestination.TodoReminder
            val address = secureStudyUrl(target) ?: return null
            val path = address.encodedPath
            val adminCase = path in setOf("/admin/report", "/admin/appeal") ||
                path.startsWith("/admin/report/") || path.startsWith("/admin/appeal/")
            if (!adminCase) return null
            val query = address.encodedQuery.takeIf(String::isNotEmpty)
            NotificationDestination.Admin(if (query == null) path else "$path?$query")
        }
        else -> null
    }
}
