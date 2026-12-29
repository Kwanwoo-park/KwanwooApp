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
import com.kwanwoo.app.core.navigation.adminOperationsPath
import com.kwanwoo.app.core.navigation.roomIdPattern
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.openedPush
import com.kwanwoo.app.data.pushToken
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
    private var incomingRevision = 0
    private var openedCallId: String? = null
    val openedFromPush get() = incomingCall != null && incomingCall?.callId == openedCallId

    suspend fun openCall(notification: RemoteNotification): Boolean {
        val target = notification.callTarget() ?: return false
        val live = api.loadIncomingCall(target.roomId)
        incomingRevision++
        if (live == null || live.roomId != target.roomId || live.callId != target.callId || live.callId == dismissedCallId) {
            if (incomingCall?.callId == target.callId) incomingCall = null
            return false
        }
        openedCallId = live.callId
        incomingCall = live
        return true
    }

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
        if (api.chatClient.current?.calls != true) {
            if (!openedFromPush) incomingCall = null
            return
        }
        do {
            var wait = 8_000L
            try {
                val revision = incomingRevision
                val live = api.loadIncomingCall()
                // A push tap may have already fetched a newer, room-specific result.
                if (revision == incomingRevision && api.chatClient.current?.calls == true) {
                    incomingCall = live?.takeUnless { it.callId == dismissedCallId }
                }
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
                                if (isForeground() && event.readStatus == "UNREAD" && event.notiGroup != "CALL" &&
                                    (event.notiGroup != "CHAT" || api.chatClient.current?.messages == true)
                                ) {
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
    val showCalls = api.chatClient.current?.calls == true
    LaunchedEffect(state, foreground, callInProgress, state.callRevision, showCalls) {
        if (loggedIn && !callInProgress) state.pollIncomingCalls(foreground) { unauthorized() }
    }
    val call = state.incomingCall
    DisposableEffect(state, callAlerts, call?.callId, state.openedFromPush, showCalls) {
        // Registered devices receive their own background alert from FCM or APNs.
        if (loggedIn && showCalls && call != null && !state.openedFromPush && openedPush.value == null &&
            (foreground || pushToken.value == null)
        ) {
            callAlerts.show(call)
        }
        onDispose { call?.let { callAlerts.dismiss(it.callId) } }
    }
    val banner = state.banner
    val showMessages = api.chatClient.current?.messages == true
    LaunchedEffect(state, banner, showMessages) {
        if (banner?.notiGroup == "CHAT" && !showMessages) {
            state.dismissBanner(banner)
        } else if (banner != null) {
            delay(5_000)
            state.dismissBanner(banner)
        }
    }
    return state
}

internal data class CallTarget(val roomId: String, val callId: String)

internal fun RemoteNotification.callTarget(): CallTarget? {
    if (notiGroup != "CALL") return null
    val link = url?.let(::secureStudyUrl)?.takeIf { it.encodedPath == "/chat/chatRoom" } ?: return null
    fun identifier(key: String) = link.parameters.getAll(key)?.singleOrNull()?.takeIf(roomIdPattern::matches)
    return CallTarget(identifier("roomId") ?: return null, identifier("callId") ?: return null)
}

internal sealed interface NotificationDestination {
    data object Followers : NotificationDestination
    data object TodoReminder : NotificationDestination
    data class TemplateOrders(val sales: Boolean) : NotificationDestination
    data class Challenge(val key: String) : NotificationDestination
    data class Post(val id: Long, val showComments: Boolean, val commentId: Long? = null, val replyId: Long? = null) : NotificationDestination
    data class Todo(val id: Long) : NotificationDestination
    data class Collaboration(val room: String, val target: String) : NotificationDestination
    data class Chat(val roomId: String, val messageId: String? = null) : NotificationDestination
    data class Support(val received: Boolean) : NotificationDestination
    data class SplitBill(val id: Long) : NotificationDestination
    data class Account(val number: String) : NotificationDestination
    data class Admin(val path: String) : NotificationDestination
}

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
        "TRAN" -> when {
            target == "support-received" || target == "support-sent" -> NotificationDestination.Support(target == "support-received")
            target.startsWith("split-") -> target.removePrefix("split-")
                .takeIf { it.matches(Regex("[1-9][0-9]{0,18}")) }?.toLongOrNull()?.let { NotificationDestination.SplitBill(it) }
            target == "template-sales" || target == "template-orders" -> NotificationDestination.TemplateOrders(target == "template-sales")
            else -> target.takeIf(String::isNotBlank)?.let { NotificationDestination.Account(it) }
        }
        "ADMIN" -> {
            if (isTodoReminder()) return targetId?.toLongOrNull()?.takeIf { it > 0 }?.let { NotificationDestination.Todo(it) }
                ?: NotificationDestination.TodoReminder
            val address = secureStudyUrl(target) ?: return null
            val path = address.encodedPath
            if (path == "/studio" && address.fragment.startsWith("challenges/")) {
                val key = address.fragment.removePrefix("challenges/")
                if (com.kwanwoo.app.core.navigation.traceFormat.matches(key)) return NotificationDestination.Challenge(key)
                return null
            }
            if (path == "/admin/operations" || path == "/studio" && address.fragment == "ops") {
                return NotificationDestination.Admin(address.adminOperationsPath())
            }
            val adminCase = path in setOf("/admin/report", "/admin/appeal") ||
                path.startsWith("/admin/report/") || path.startsWith("/admin/appeal/")
            if (!adminCase) return null
            val query = address.encodedQuery.takeIf(String::isNotEmpty)
            NotificationDestination.Admin(if (query == null) path else "$path?$query")
        }
        else -> null
    }
}
