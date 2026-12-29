package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.storage.MAX_ATTACHMENTS
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.core.storage.rememberPhotoPicker
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.AppBackButton
import com.kwanwoo.app.feature.board.rememberBoardPreviews
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.requestError
import io.ktor.util.date.GMTDate
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun ChatRoomScreen(
    room: ChatRoom,
    api: KwanwooApi,
    owner: RemoteMember,
    links: ChatMessageLinks,
    appInForeground: Boolean,
    inCall: Boolean,
    startMessageId: String? = null,
    onManage: (() -> Unit)? = null,
    onTeam: (() -> Unit)? = null,
    onSplit: () -> Unit,
    onResources: (() -> Unit)? = null,
    onBack: () -> Unit,
    onLeave: () -> Unit,
    onShare: (String) -> Unit,
    onVoiceCall: () -> Unit,
    onJoin: (VoiceCall) -> Unit,
    onUnauthorized: () -> Unit,
    onSuspended: (String) -> Unit,
) {
    val memberId = owner.id
    val isAdmin = owner.role == "ADMIN"
    val email = owner.email
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val store = rememberDraftStore()
    val composer = remember(store, memberId, room.roomId) { ChatComposer(store, memberId, room.roomId) }
    val session = remember(api, composer, email) { ChatSession(api, email, composer) }
    val history = session.history
    val hint = rememberRoomUpdates(api, session)
    val state = remember(session, listState) { ChatRoomState(listState, startMessageId) }
    val presence = rememberRoomPresence(state, session, api, room.roomId, appInForeground, onUnauthorized)
    var canCall by remember(session) { mutableStateOf(room.participants.isNotEmpty()) }
    LaunchedEffect(session, history.activity.members, appInForeground) {
        if (appInForeground) {
            try {
                canCall = api.loadRoomDetails(room.roomId).participants.size >= 2
            } catch (exception: Exception) {
                exception.requestError("참여자 조회 실패", onUnauthorized)
            }
        }
    }
    LaunchedEffect(state, history.activity.removed) {
        state.search.results = state.search.results?.filterNot { it.id in history.activity.removed }
    }
    LaunchedEffect(state, startMessageId) {
        if (!inCall && startMessageId != null) state.dialog = RoomDialog.Reference(startMessageId)
    }
    LaunchedEffect(state, inCall) {
        if (inCall) {
            state.feature = null
            state.dialog = null
        }
    }
    var preference by remember(room.roomId) { mutableStateOf<RoomPreference?>(null) }
    LaunchedEffect(room.roomId, onManage != null, appInForeground) {
        if (onManage != null && appInForeground) {
            try {
                preference = api.roomPreferences().find { it.roomId == room.roomId }
            } catch (exception: Exception) {
                exception.requestError("공지 조회 실패", onUnauthorized)
            }
        }
    }
    val messages = history.messages
    val ordered = history.ordered
    LaunchedEffect(history.loaded, ordered) {
        if (!history.loaded) return@LaunchedEffect
        delay(350)
        val preview = ordered.take(50).asReversed().filter { !it.deleted && !it.censored }.joinToString("\n") {
            it.sender + " · " + it.time + "\n" + if (it.type == "IMAGE") "사진" else it.body
        }
        api.offline?.put(memberId, "chat:" + room.roomId, "채팅 · " + room.name, preview.ifBlank { "메시지가 없습니다." })
    }
    val unread = history.unread
    val boardPreviews = rememberBoardPreviews(api, room.roomId, messages, appInForeground, onUnauthorized)
    val directory = composer.attachments.directory
    val pickPhotos = rememberPhotoPicker(MAX_ATTACHMENTS - session.photos.size, directory, session::attach)
    DisposableEffect(session) { onDispose { if (directory == null) session.clearPhotos() } }
    val replyTargetId = composer.value.replyId
    val quoteRemoved = replyTargetId != null && history.isRemoved(replyTargetId)
    LaunchedEffect(replyTargetId, quoteRemoved) {
        if (quoteRemoved) composer.replyTo(null)
    }

    val feature = state.feature
    if (feature != null) {
        RoomFeaturesScreen(
            api, room.roomId, room.name, feature, history.activity,
            onBack = { state.feature = null }, onShare = onShare, onCall = onVoiceCall, onLeave = {
                composer.clear()
                onLeave()
            },
            onMember = links.onMember, onUnauthorized = onUnauthorized, onResources = onResources,
        )
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding().imePadding()) {
        ChatRoomHeader(
            room, onBack, if (inCall || !canCall) null else onVoiceCall,
            onSearch = { state.dialog = RoomDialog.Search },
            onDetails = { state.feature = RoomFeature.DETAILS },
        )
        ClientTools(api, session, onJoin, showTools = !inCall, hint = hint, foreground = appInForeground)
        if (!inCall) Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (onTeam != null) TextButton(onClick = onTeam) { Text("모임 · 그룹 할 일") }
            if (onManage != null) TextButton(onClick = onManage) { Text("방 관리 · 예약") }
            TextButton(onClick = onSplit) { Text("더치페이") }
            if (onResources != null) TextButton(onClick = onResources) { Text("자료함") }
        }
        if (!inCall && onManage != null) {
            preference?.let { row ->
                if (row.notice != null && row.noticeId != null && !history.isRemoved(row.noticeId)) {
                    TextButton(onClick = { state.dialog = RoomDialog.Reference(row.noticeId) }) {
                        Text("공지 · ${row.notice}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        HorizontalDivider()
        if (session.connectionError != null || !session.connected) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(session.connectionError ?: "채팅에 연결 중입니다", modifier = Modifier.weight(1f))
                if (session.connectionError != null) TextButton(onClick = { session.reconnect() }) { Text("다시 연결") }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            reverseLayout = true,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(ordered, key = { _, message -> message.id }) { index, message ->
                Column {
                    val date = message.registeredAt.substringBefore('T')
                    if (date != ordered.getOrNull(index + 1)?.registeredAt?.substringBefore('T')) {
                        chatDateLabel(date)?.let { ChatSeparator(it) }
                    }
                    if (message.id == unread) ChatSeparator("여기까지 읽었습니다")
                    MessageBubble(
                        api = api,
                        message = message,
                        quoted = message.replyToId?.let(messages::get),
                        boardPreviews = boardPreviews,
                        highlighted = state.highlightedId == message.id,
                        isAdmin = isAdmin,
                        serverNow = presence::serverNow,
                        links = links,
                        onQuote = { composer.replyTo(message.id) },
                        showDialog = { state.dialog = it },
                    )
                }
            }
            val cursor = history.nextPage
            if (cursor != null) item {
                TextButton(
                    enabled = !session.loadingOlder,
                    onClick = { scope.launch { session.loadOlder(cursor, onUnauthorized) } },
                ) { Text(if (session.loadingOlder) "불러오는 중…" else "이전 메시지") }
            }
            if (history.loaded && ordered.isEmpty()) item { Text("아직 메시지가 없습니다") }
        }
        if (state.unseenMessages > 0) {
            TextButton(
                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text("새 메시지 ${state.unseenMessages}개 · 최신 메시지로 이동") }
        }
        session.waiting.firstOrNull()?.let { next ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("전송 대기 " + session.waiting.size + " · " + next.message, Modifier.weight(1f), maxLines = 1)
                if (next.id in api.chatClient.blocked) {
                    TextButton(onClick = { api.chatClient.blocked.remove(next.id) }) { Text("재시도") }
                }
                TextButton(enabled = api.chatClient.transmitting != next.id, onClick = {
                    api.offline?.discard(next.id)
                    api.chatClient.blocked.remove(next.id)
                }) { Text("취소") }
            }
        }
        MessageInput(session, pickPhotos) {
            session.sendDraft(scope, onUnauthorized, onSuspended) { listState.requestScrollToItem(0) }
        }
    }

    ChatRoomDialogs(state, api, room.roomId, history, isAdmin, onUnauthorized)
}

internal fun chatDateLabel(date: String): String? {
    val instant = Instant.parseOrNull("${date}T00:00:00Z") ?: return null
    val day = GMTDate(instant.toEpochMilliseconds())
    return "${day.year}년 ${day.month.ordinal + 1}월 ${day.dayOfMonth}일 (${"월화수목금토일"[day.dayOfWeek.ordinal]})"
}

@Composable
private fun ChatSeparator(label: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ChatRoomHeader(
    room: ChatRoom,
    onBack: () -> Unit,
    onCall: (() -> Unit)?,
    onSearch: () -> Unit,
    onDetails: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppBackButton(onBack)
        Text(room.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (onCall != null) {
            IconButton(onClick = onCall) { Icon(Icons.Outlined.Call, "음성·영상 통화", tint = MaterialTheme.colorScheme.primary) }
        }
        IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "대화 검색") }
        IconButton(onClick = onDetails) { Icon(Icons.Outlined.Menu, "채팅방 상세") }
    }
}
