package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.core.storage.MAX_ATTACHMENTS
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.core.storage.rememberPhotoPicker
import com.kwanwoo.app.data.BoardPreview
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.feature.board.SharedBoardCard
import com.kwanwoo.app.feature.board.rememberBoardPreviews
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.member.ReportTargetType
import com.kwanwoo.app.feature.todo.TodoSource
import com.kwanwoo.app.ui.LinkedTaskDialog
import com.kwanwoo.app.ui.model.ChatMessage
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.requestError
import io.ktor.util.date.GMTDate
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun ChatRoomScreen(
    onRooftop: () -> Unit,
    room: ChatRoom,
    api: KwanwooApi,
    email: String?,
    memberId: Long,
    isAdmin: Boolean,
    appInForeground: Boolean,
    startMessageId: String? = null,
    onManage: (() -> Unit)? = null,
    onTeam: (() -> Unit)? = null,
    onReact: ((String) -> Unit)? = null,
    onFilm: ((Long, Int) -> Unit)? = null,
    onBack: () -> Unit,
    onLeave: () -> Unit,
    onShare: (String) -> Unit,
    onOpenBoard: (Long) -> Unit,
    onVoiceCall: () -> Unit,
    onMember: (RemoteMember) -> Unit,
    onReport: (ReportTarget) -> Unit,
    onUnauthorized: () -> Unit,
    onSuspended: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val store = rememberDraftStore()
    val composer = remember(store, memberId, room.roomId) { ChatComposer(store, memberId, room.roomId) }
    val session = remember(api, composer, email) { ChatSession(api, room.roomId, email, composer) }
    val history = session.history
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
        kotlinx.coroutines.delay(350)
        val preview = ordered.take(50).asReversed().filter { !it.deleted && !it.censored }.joinToString("\n") {
            it.sender + " · " + it.time + "\n" + if (it.type == "IMAGE") "사진" else it.body
        }
        api.offline?.put(memberId, "chat:" + room.roomId, "채팅 · " + room.name, preview.ifBlank { "메시지가 없습니다." })
    }
    val unread = history.unread
    val presence = remember(session, appInForeground) { ChatPresence() }
    val boardPreviews = rememberBoardPreviews(api, room.roomId, messages, appInForeground, onUnauthorized)
    val directory = composer.attachments.directory
    val pickPhotos = rememberPhotoPicker(MAX_ATTACHMENTS - session.photos.size, directory, session::attach)
    DisposableEffect(session) { onDispose { if (directory == null) session.clearPhotos() } }

    var roomFeature by remember(session) { mutableStateOf<RoomFeature?>(null) }
    var mutation by remember(session) { mutableStateOf<MessageAction?>(null) }
    val replyTargetId = composer.value.replyId
    var referenceId by remember(room.roomId, startMessageId) { mutableStateOf(startMessageId) }
    var searching by remember(session) { mutableStateOf(false) }
    val searchState = remember(session) { ChatSearchState() }
    var taskMessage by remember(session) { mutableStateOf<String?>(null) }
    var referenceError by remember(referenceId) { mutableStateOf<String?>(null) }
    var highlightedId by remember(session) { mutableStateOf<String?>(null) }
    var preview by remember(session) { mutableStateOf<Pair<String, Int>?>(null) }
    var unseenMessages by remember(session) { mutableIntStateOf(0) }
    val quoteRemoved = replyTargetId != null && history.isRemoved(replyTargetId)
    LaunchedEffect(replyTargetId, quoteRemoved) {
        if (quoteRemoved) composer.update(composer.value.copy(replyId = null))
    }

    fun atLatestMessage() = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0

    LaunchedEffect(presence) {
        if (appInForeground) presence.track(api, room.roomId, onUnauthorized)
    }
    LaunchedEffect(presence, session.retry) {
        if (!appInForeground) return@LaunchedEffect
        session.connect(presence, onUnauthorized) { count ->
            if (atLatestMessage() && roomFeature == null) {
                listState.requestScrollToItem(0)
            } else {
                unseenMessages += count
            }
        }
    }

    LaunchedEffect(history, referenceId) {
        val id = referenceId ?: return@LaunchedEffect
        try {
            val index = history.referenceIndex(id)
            if (index >= 0) {
                listState.requestScrollToItem(index)
                highlightedId = id
            }
            referenceId = null
        } catch (exception: Exception) {
            referenceError = if (exception is ApiException && exception.statusCode == 404) "원본 메시지를 볼 수 없습니다"
                else exception.requestError("원본 메시지를 불러오지 못했습니다", onUnauthorized)
        }
    }

    LaunchedEffect(room.roomId, highlightedId) {
        if (highlightedId != null) {
            delay(3_000)
            highlightedId = null
        }
    }

    LaunchedEffect(presence, roomFeature, searching, referenceId, preview, appInForeground) {
        if (appInForeground && roomFeature == null && !searching && referenceId == null && preview == null) {
            snapshotFlow { if (atLatestMessage()) history.ordered.firstOrNull()?.id else null }.collect { id ->
                if (id != null) unseenMessages = 0
                presence.markRead(id)
            }
        } else {
            presence.markRead(null)
        }
    }

    val feature = roomFeature
    if (feature != null) {
        RoomFeaturesScreen(
            api, room.roomId, room.name, feature, history.activity,
            onBack = { roomFeature = null }, onShare = onShare, onCall = onVoiceCall, onLeave = {
                session.clearPhotos()
                composer.update(ChatInput())
                onLeave()
            },
            onMember = onMember, onUnauthorized = onUnauthorized,
        )
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding().imePadding()) {
        ChatRoomHeader(
            room, onBack, onVoiceCall,
            onSearch = { searching = true },
            onDetails = { roomFeature = RoomFeature.DETAILS },
        )
        if (onManage != null) androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            if (onTeam != null) TextButton(onClick = onTeam) { Text("그룹 할 일 · 고정") }
            androidx.compose.material3.TextButton(onClick = onManage) { Text("방 관리 · 예약") }
            preference?.let { row ->
                if (row.notice != null && row.noticeId != null && !history.isRemoved(row.noticeId)) {
                    androidx.compose.material3.TextButton(onClick = { referenceId = row.noticeId }) {
                        Text("공지 · ${row.notice}", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
                        onRooftop = onRooftop,
                        studioApi = api, onFilm = onFilm, onReact = onReact,
                        message = message,
                        boardPreviews = boardPreviews,
                        onOpenBoard = onOpenBoard,
                        quoted = message.replyToId?.let(messages::get),
                        isAdmin = isAdmin,
                        highlighted = highlightedId == message.id,
                        serverNow = presence::serverNow,
                        onQuote = { composer.update(composer.value.copy(replyId = message.id)) },
                        onOpenQuote = { referenceId = it },
                        onSaveTask = { taskMessage = message.id },
                        onOpenProfile = message.author?.takeIf { it.id > 0 && it.email.isNotBlank() }?.let { author -> { onMember(author) } },
                        onOpenPhoto = { preview = message.id to it },
                        onEdit = { mutation = MessageAction.Edit(message) },
                        onDelete = { mutation = MessageAction.Delete(message, it) },
                        onReport = if (!message.mine) ({
                            onReport(ReportTarget(ReportTargetType.CHAT_MESSAGE, message.id, message.body))
                        }) else null,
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
        if (unseenMessages > 0) {
            TextButton(
                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text("새 메시지 ${unseenMessages}개 · 최신 메시지로 이동") }
        }
        MessageInput(session, composer, pickPhotos) {
            session.sendDraft(scope, onUnauthorized, onSuspended) { listState.requestScrollToItem(0) }
        }
    }

    if (searching) ChatSearchDialog(api, room.roomId, searchState, onUnauthorized, { searching = false }, { id ->
        searching = false
        referenceId = id
    })
    taskMessage?.let { id ->
        LinkedTaskDialog(api, TodoSource(roomId = room.roomId, messageId = id), onUnauthorized) { taskMessage = null }
    }

    if (referenceId != null) AlertDialog(
        onDismissRequest = { referenceId = null },
        title = { Text("인용한 메시지") },
        text = { Text(referenceError ?: "원본 메시지를 불러오는 중…") },
        confirmButton = { TextButton(onClick = { referenceId = null }) { Text("닫기") } },
    )

    preview?.let { (id, index) ->
        val urls = messages[id]?.images.orEmpty()
        if (index in urls.indices) ChatPhotoGallery(ChatPhotoSelection(urls, index)) { preview = null }
    }
    mutation?.let { action ->
        MessageActionDialog(action, history, isAdmin, onUnauthorized) { mutation = null }
    }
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
    onCall: () -> Unit,
    onSearch: () -> Unit,
    onDetails: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") }
        Text(room.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (room.participants.isNotEmpty()) {
            IconButton(onClick = onCall) { Icon(Icons.Outlined.Call, "음성·영상 통화", tint = MaterialTheme.colorScheme.primary) }
        }
        IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "대화 검색") }
        IconButton(onClick = onDetails) { Icon(Icons.Outlined.Menu, "채팅방 상세") }
    }
}

@Composable
private fun MessageBubble(
    studioApi: com.kwanwoo.app.data.KwanwooApi, onFilm: ((Long, Int) -> Unit)?, onReact: ((String) -> Unit)?,
    onRooftop: () -> Unit,
    message: ChatMessage,
    boardPreviews: Map<Long, BoardPreview?>,
    onOpenBoard: (Long) -> Unit,
    quoted: ChatMessage?,
    isAdmin: Boolean,
    highlighted: Boolean,
    serverNow: () -> Instant?,
    onQuote: () -> Unit,
    onOpenQuote: (String) -> Unit,
    onSaveTask: () -> Unit,
    onOpenProfile: (() -> Unit)?,
    onOpenPhoto: (Int) -> Unit,
    onEdit: () -> Unit,
    onDelete: (Boolean) -> Unit,
    onReport: (() -> Unit)?,
) {
    if (message.deleted || message.type == "ENTER" || message.type == "QUIT") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Text(message.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    var menuOpen by remember { mutableStateOf(false) }
    val row = Modifier.fillMaxWidth().then(
        if (highlighted) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp)) else Modifier,
    )
    val profileClick = onOpenProfile?.let { Modifier.clickable(onClickLabel = "프로필 열기", onClick = it) } ?: Modifier
    Row(row, horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start) {
        if (!message.mine) Avatar(message.sender, Modifier.size(32.dp).then(profileClick), imageUrl = message.author?.profile?.absoluteServerUrl())
        Column(
            modifier = Modifier.padding(horizontal = 7.dp).fillMaxWidth(0.72f),
            horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start,
        ) {
            if (!message.mine) Text(message.sender, profileClick, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Surface(
                color = if (message.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (message.mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    message.replyToId?.let { id ->
                        Column(Modifier.fillMaxWidth().clickable { onOpenQuote(id) }.padding(vertical = 2.dp)) {
                            Text(quoted?.sender?.takeIf { it.isNotBlank() } ?: "인용한 메시지", style = MaterialTheme.typography.labelMedium)
                            Text(quoted?.body ?: "원본 보기", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                    val video = if (onFilm!=null && !message.deleted && !message.censored)
                        com.kwanwoo.app.feature.studio.sharedVideo(message.body) else null
                    if (video != null && onFilm != null) {
                        com.kwanwoo.app.feature.studio.VideoPreview(studioApi,video.first,video.second,onFilm)
                    } else if (message.sharedBoardId != null) {
                        SharedBoardCard(message.sharedBoardId, boardPreviews, onOpenBoard)
                    } else if (message.body == "옥상 놀이터에 초대합니다.\n/playground" && !message.deleted && !message.censored) {
                        TextButton(onClick = onRooftop) { Text("옥상 놀이터에 초대합니다 · 입장하기") }
                    } else if (message.images.isEmpty()) Text(message.body)
                    message.images.forEachIndexed { index, url ->
                        AsyncImage(
                            url, "채팅 사진 ${index + 1}",
                            Modifier.fillMaxWidth().aspectRatio(1.2f).clip(RoundedCornerShape(8.dp)).clickable { onOpenPhoto(index) },
                            contentScale = ContentScale.Fit,
                        )
                    }
                }
            }
            val editLabel = when {
                message.editedByAdmin -> " · 관리자에 의해 수정됨"
                message.edited -> " · 수정됨"
                else -> ""
            }
            Text(message.time + editLabel, style = MaterialTheme.typography.labelSmall)
        }
        Column {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.MoreVert, "메시지 메뉴") }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                val actions = message.availableActions(isAdmin, serverNow())
                if (onReact!=null) DropdownMenuItem(text = { Text("반응 · 고정") }, onClick = { menuOpen = false; onReact(message.id) })
                DropdownMenuItem(text = { Text("인용 답장") }, onClick = { menuOpen = false; onQuote() })
                DropdownMenuItem(text = { Text("할 일로 저장") }, onClick = { menuOpen = false; onSaveTask() })
                if (actions.canEdit) {
                    DropdownMenuItem(text = { Text("수정") }, onClick = { menuOpen = false; onEdit() })
                }
                DropdownMenuItem(text = { Text("나에게서 삭제") }, onClick = { menuOpen = false; onDelete(false) })
                if (actions.canDeleteForAll) {
                    DropdownMenuItem(text = { Text("모두에게서 삭제") }, onClick = { menuOpen = false; onDelete(true) })
                }
                if (onReport != null) DropdownMenuItem(text = { Text("신고") }, onClick = { menuOpen = false; onReport() })
            }
        }
    }
}
