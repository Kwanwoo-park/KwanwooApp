package com.kwanwoo.app.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.kwanwoo.app.data.TodoSource
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.ChatMessageChange
import com.kwanwoo.app.data.ChatMessageLoadResponse
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.MAX_ATTACHMENTS
import com.kwanwoo.app.data.PhotoAttachment
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.ReportTarget
import com.kwanwoo.app.data.ReportTargetType
import com.kwanwoo.app.data.SendChatMessageRequest
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.confirmChatMessage
import com.kwanwoo.app.data.deleteChatMessage
import com.kwanwoo.app.data.editChatMessage
import com.kwanwoo.app.data.loadChatPage
import com.kwanwoo.app.data.loadChatReference
import com.kwanwoo.app.data.loadMissedChat
import com.kwanwoo.app.data.observeChat
import com.kwanwoo.app.data.rememberPhotoPicker
import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.data.setChatPresence
import com.kwanwoo.app.data.uploadChatPhotos
import com.kwanwoo.app.ui.model.ChatMessage
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.availableActions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun ChatRoomScreen(
    room: ChatRoom,
    api: KwanwooApi,
    email: String?,
    isAdmin: Boolean,
    appInForeground: Boolean,
    initialReferenceId: String? = null,
    onBack: () -> Unit,
    onLeave: () -> Unit,
    onShare: (String) -> Unit,
    onVoiceCall: () -> Unit,
    onMember: (RemoteMember) -> Unit,
    onReport: (ReportTarget) -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val messages = remember(room.roomId) { mutableStateMapOf<String, ChatMessage>() }
    val loadingMessages = remember(room.roomId) { Mutex() }
    var send by remember(room.roomId) { mutableStateOf<(suspend (SendChatMessageRequest) -> Unit)?>(null) }
    var pending by remember(room.roomId) { mutableStateOf<SendChatMessageRequest?>(null) }
    var pendingPhoto by remember(room.roomId) { mutableStateOf<SendChatMessageRequest?>(null) }
    var input by remember(room.roomId) { mutableStateOf("") }
    var sending by remember(room.roomId) { mutableStateOf(false) }
    var connectionError by remember(room.roomId) { mutableStateOf<String?>(null) }
    var actionError by remember(room.roomId) { mutableStateOf<String?>(null) }
    var mutationError by remember(room.roomId) { mutableStateOf<String?>(null) }
    var retry by remember(room.roomId) { mutableIntStateOf(0) }
    var roomFeature by remember(room.roomId) { mutableStateOf<RoomFeature?>(null) }
    var pollRevision by remember(room.roomId) { mutableIntStateOf(0) }
    var nextPage by remember(room.roomId) { mutableStateOf<Int?>(null) }
    var didLoad by remember(room.roomId) { mutableStateOf(false) }
    var loadingOlder by remember(room.roomId) { mutableStateOf(false) }
    var editing by remember(room.roomId) { mutableStateOf<ChatMessage?>(null) }
    var deleting by remember(room.roomId) { mutableStateOf<Pair<ChatMessage, Boolean>?>(null) }
    var updating by remember(room.roomId) { mutableStateOf(false) }
    var replyTargetId by remember(room.roomId) { mutableStateOf<String?>(null) }
    var referenceId by remember(room.roomId, initialReferenceId) { mutableStateOf(initialReferenceId) }
    var searching by remember(room.roomId) { mutableStateOf(false) }
    var taskMessage by remember(room.roomId) { mutableStateOf<String?>(null) }
    var referenceError by remember(referenceId) { mutableStateOf<String?>(null) }
    var highlightedReference by remember(room.roomId) { mutableStateOf<String?>(null) }
    var preview by remember(room.roomId) { mutableStateOf<ChatPhotoSelection?>(null) }
    var unseenMessages by remember(room.roomId) { mutableIntStateOf(0) }
    val presenceStarted = remember(room.roomId, appInForeground) { CompletableDeferred<TimeMark?>() }
    var serverClock by remember(room.roomId, appInForeground) { mutableStateOf<ChatServerClock?>(null) }
    val ordered = messages.values.sortedWith(chatMessageOrder)
    val replyTarget = replyTargetId?.let(messages::get)?.takeUnless { it.deleted }
    val photos = remember(room.roomId) { mutableStateListOf<PhotoAttachment>() }
    val pickPhotos = rememberPhotoPicker(MAX_ATTACHMENTS - photos.size) { selection ->
        val available = if (sending || pendingPhoto != null) 0 else MAX_ATTACHMENTS - photos.size
        photos.addAll(selection.photos.take(available))
        selection.photos.drop(available).forEach(PhotoAttachment::discard)
        actionError = selection.error
    }
    DisposableEffect(photos) { onDispose { photos.forEach(PhotoAttachment::discard) } }

    fun clearPhotoDraft() {
        photos.forEach(PhotoAttachment::discard)
        photos.clear()
        pendingPhoto = null
    }

    fun atLatestMessage(): Boolean = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0

    fun merge(page: ChatMessageLoadResponse, announce: Boolean = false) {
        val newMessages = if (announce && didLoad) page.message.count { message ->
            message.id !in messages && (message.type == "TALK" || message.type == "IMAGE") &&
                message.status != "DELETED_FOR_ALL" && message.member?.email != email
        } else 0
        val keepAtLatest = atLatestMessage() && roomFeature == null
        page.message.forEach { message ->
            messages[message.id] = message.toChatMessage(email, page.img[message.id].orEmpty().map { it.imgSrc })
        }
        if (newMessages > 0) {
            if (keepAtLatest) listState.requestScrollToItem(0) else unseenMessages += newMessages
        }
    }

    suspend fun loadLatest(presenceTime: TimeMark? = null, announce: Boolean = false) = loadingMessages.withLock {
        val page = api.loadChatPage(room.roomId)
        if (presenceTime != null) {
            page.lastReadAt?.let(::serverLocalTime)?.let { serverClock = ChatServerClock(it, presenceTime) }
        }
        merge(page, announce)
        if (!didLoad) nextPage = nextPageIndex(0, page.nextCursor)
        didLoad = true
        page.message.maxWithOrNull(compareBy({ it.registerTime }, { it.id }))?.id
    }

    suspend fun catchUpAfter(lastSeenId: String?) {
        if (lastSeenId == null) {
            loadLatest(announce = true)
            return
        }
        try {
            loadingMessages.withLock {
                var cursor: String = lastSeenId
                while (true) {
                    val missed = api.loadMissedChat(room.roomId, cursor)
                    merge(missed, announce = true)
                    val next = missed.message.lastOrNull()?.id
                    if (!missed.hasMore || next == null || next == cursor) break
                    cursor = next
                }
            }
        } catch (exception: ApiException) {
            if (exception.statusCode != 404) throw exception
            loadLatest(announce = true)
        }
    }

    suspend fun applyLiveChange(change: ChatMessageChange?) {
        val id = change?.id
        if (change == null || id == null) {
            loadLatest(announce = true)
            return
        }
        loadingMessages.withLock {
            val current = messages[id] ?: return@withLock
            messages[id] = if (change.action == "DELETED_FOR_ALL") {
                current.copy(
                    body = change.message ?: "삭제된 메시지입니다",
                    deleted = true,
                    images = emptyList(),
                )
            } else {
                current.copy(
                    body = change.message ?: current.body,
                    edited = true,
                    editedByAdmin = change.editedByAdmin,
                )
            }
        }
    }

    fun loadOlderMessages(pageIndex: Int) {
        if (loadingOlder) return
        loadingOlder = true
        actionError = null
        scope.launch {
            try {
                loadingMessages.withLock {
                    val page = api.loadChatPage(room.roomId, pageIndex)
                    merge(page)
                    nextPage = nextPageIndex(pageIndex, page.nextCursor)
                }
            } catch (exception: Exception) {
                actionError = exception.requestError("이전 메시지를 불러오지 못했습니다", onUnauthorized)
            } finally {
                loadingOlder = false
            }
        }
    }

    fun canSendDraft(): Boolean = !sending && send != null && (photos.isNotEmpty() || input.isNotBlank())

    fun sendDraft() {
        if (!canSendDraft()) return
        sending = true
        actionError = null
        scope.launch {
            val sendingPhoto = photos.isNotEmpty()
            try {
                val request = if (sendingPhoto) {
                    pendingPhoto ?: SendChatMessageRequest(
                        id = api.uploadChatPhotos(room.roomId, photos.toList()),
                        message = "사진을 보냈습니다",
                        type = "IMAGE",
                        roomId = room.roomId,
                    ).also { pendingPhoto = it }
                } else {
                    val text = input.trim()
                    val replyToId = replyTarget?.id
                    val retryRequest = pending?.takeIf { it.message == text && it.replyToId == replyToId }
                    val textRequest = retryRequest ?: SendChatMessageRequest(
                        id = Uuid.random().toString(),
                        message = text,
                        type = "TALK",
                        roomId = room.roomId,
                        replyToId = replyToId,
                    )
                    pending = textRequest
                    textRequest
                }

                // Uploads can finish after a reconnect, so use the current connection here.
                val transmit = send ?: throw ApiException("채팅에 다시 연결한 뒤 전송해 주세요")
                transmit(request)
                val saved = api.confirmChatMessage(request)
                messages[saved.id] = saved.toChatMessage(email)
                listState.requestScrollToItem(0)

                if (sendingPhoto) {
                    clearPhotoDraft()
                } else {
                    pending = null
                    input = ""
                    replyTargetId = null
                }
            } catch (exception: Exception) {
                actionError = exception.requestError("메시지를 보내지 못했습니다. 다시 시도해 주세요.", onUnauthorized)
            } finally {
                sending = false
            }
        }
    }

    LaunchedEffect(room.roomId, appInForeground) {
        if (!appInForeground) return@LaunchedEffect
        var activated = false
        try {
            while (true) {
                try {
                    api.setChatPresence(room.roomId, active = true)
                    activated = true
                    presenceStarted.complete(TimeSource.Monotonic.markNow())
                } catch (exception: Exception) {
                    exception.requestError("채팅방 접속 상태를 갱신하지 못했습니다", onUnauthorized)
                    presenceStarted.complete(null)
                    if (exception is ApiException && exception.statusCode in setOf(401, 403, 404)) break
                }
                delay(60_000L)
            }
        } finally {
            if (activated) withContext(NonCancellable) {
                withTimeoutOrNull(3_000) { runCatching { api.setChatPresence(room.roomId, active = false) } }
            }
        }
    }

    LaunchedEffect(room.roomId, referenceId) {
        val id = referenceId ?: return@LaunchedEffect
        try {
            loadingMessages.withLock {
                if (!messages.containsKey(id)) {
                    val result = api.loadChatReference(room.roomId, id)
                    messages[id] = result.message.toChatMessage(email, result.img[id].orEmpty().map { it.imgSrc })
                }
                val index = messages.values.sortedWith(chatMessageOrder).indexOfFirst { it.id == id }
                if (index >= 0) {
                    listState.requestScrollToItem(index)
                    highlightedReference = id
                }
            }
            referenceId = null
        } catch (exception: Exception) {
            referenceError = if (exception is ApiException && exception.statusCode == 404) "원본 메시지를 볼 수 없습니다"
                else exception.requestError("원본 메시지를 불러오지 못했습니다", onUnauthorized)
        }
    }

    LaunchedEffect(room.roomId, highlightedReference) {
        if (highlightedReference != null) {
            delay(3_000)
            highlightedReference = null
        }
    }

    LaunchedEffect(room.roomId, roomFeature) {
        if (roomFeature == null) snapshotFlow { atLatestMessage() }.collect { atLatest ->
            if (atLatest) unseenMessages = 0
        }
    }

    LaunchedEffect(room.roomId, retry, appInForeground) {
        if (!appInForeground) return@LaunchedEffect
        var backoff = 1_000L
        while (true) {
            try {
                val lastSeen = messages.values.maxWithOrNull(compareBy({ it.registeredAt }, { it.id }))?.id
                // The page carries the server-local read time from the successful presence request.
                val presenceTime = if (serverClock == null) {
                    withTimeoutOrNull(2_000) { presenceStarted.await() }?.takeIf { it.elapsedNow() < 2.seconds }
                } else null
                val latestId = loadLatest(presenceTime, announce = true)
                api.observeChat(room.roomId, onReady = { sendFrame ->
                    catchUpAfter(lastSeen ?: latestId)
                    send = sendFrame
                    connectionError = null
                    backoff = 1_000L
                    pollRevision++
                }, onMessage = ::applyLiveChange, onPollUpdated = { pollRevision++ })
                connectionError = "채팅 연결이 끊겼습니다. 다시 연결 중입니다."
            } catch (exception: Exception) {
                connectionError = exception.requestError("채팅에 연결하지 못했습니다", onUnauthorized)
                if (exception is ApiException && exception.statusCode in setOf(401, 403, 404)) break
            } finally {
                send = null
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(15_000)
        }
    }

    val feature = roomFeature
    if (feature != null) {
        RoomFeaturesScreen(
            api, room.roomId, room.name, feature, pollRevision,
            onBack = { roomFeature = null }, onShare = onShare, onCall = onVoiceCall, onLeave = onLeave,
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
        HorizontalDivider()
        if (connectionError != null || send == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(connectionError ?: "채팅에 연결 중입니다", modifier = Modifier.weight(1f))
                if (connectionError != null) TextButton(onClick = { connectionError = null; retry++ }) { Text("다시 연결") }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            reverseLayout = true,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(ordered, key = { it.id }) { message ->
                MessageBubble(
                    message = message,
                    quoted = message.replyToId?.let(messages::get),
                    isAdmin = isAdmin,
                    highlighted = highlightedReference == message.id,
                    serverNow = { serverClock?.now() },
                    onQuote = { replyTargetId = message.id },
                    onOpenQuote = { referenceId = it },
                    onSaveTask = { taskMessage = message.id },
                    onOpenProfile = message.author?.takeIf { it.id > 0 && it.email.isNotBlank() }?.let { author -> { onMember(author) } },
                    onOpenPhoto = { preview = ChatPhotoSelection(message.images, it) },
                    onEdit = {
                        mutationError = null
                        editing = message
                    },
                    onDelete = { forEveryone ->
                        mutationError = null
                        deleting = message to forEveryone
                    },
                    onReport = if (!message.mine) ({
                        onReport(ReportTarget(ReportTargetType.CHAT_MESSAGE, message.id, message.body))
                    }) else null,
                )
            }
            val cursor = nextPage
            if (cursor != null) item {
                TextButton(enabled = !loadingOlder, onClick = { loadOlderMessages(cursor) }) { Text(if (loadingOlder) "불러오는 중…" else "이전 메시지") }
            }
            if (didLoad && ordered.isEmpty()) item { Text("아직 메시지가 없습니다") }
        }
        if (unseenMessages > 0) {
            TextButton(
                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text("새 메시지 ${unseenMessages}개 · 최신 메시지로 이동") }
        }
        actionError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        replyTarget?.takeIf { photos.isEmpty() }?.let { target ->
            Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text("${target.sender}님에게 답장", style = MaterialTheme.typography.labelMedium)
                        Text(target.body, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(enabled = !sending, onClick = { replyTargetId = null }) { Text("취소") }
                }
            }
        }
        if (photos.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                AttachmentPreviews(photos, !sending && pendingPhoto == null) { photo ->
                    photos.remove(photo)
                    photo.discard()
                }
                if (pendingPhoto != null) TextButton(enabled = !sending, onClick = ::clearPhotoDraft) { Text("첨부 취소") }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(enabled = !sending && pendingPhoto == null && photos.size < MAX_ATTACHMENTS, onClick = pickPhotos) {
                Icon(Icons.Outlined.AddPhotoAlternate, "사진 첨부")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { if (it.length <= 255) input = it },
                enabled = !sending && photos.isEmpty(),
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (photos.isEmpty()) "보낼 메시지를 입력하세요." else "사진 ${photos.size}장") },
                maxLines = 4,
                shape = RoundedCornerShape(6.dp),
            )
            Button(enabled = canSendDraft(), onClick = ::sendDraft, shape = RoundedCornerShape(6.dp)) {
                Text(if (sending) "전송 중" else "전송")
            }
        }
    }

    if (searching) ChatSearchDialog(api, room.roomId, onUnauthorized, { searching = false }, { id ->
        searching = false
        referenceId = id
    })
    taskMessage?.let { id ->
        TaskFromSourceDialog(api, TodoSource(roomId = room.roomId, messageId = id), onUnauthorized) { taskMessage = null }
    }

    if (referenceId != null) AlertDialog(
        onDismissRequest = { referenceId = null },
        title = { Text("인용한 메시지") },
        text = { Text(referenceError ?: "원본 메시지를 불러오는 중…") },
        confirmButton = { TextButton(onClick = { referenceId = null }) { Text("닫기") } },
    )

    preview?.let { ChatPhotoGallery(it) { preview = null } }

    editing?.let { message ->
        var content by remember(message.id) { mutableStateOf(message.body) }
        AlertDialog(
            onDismissRequest = { if (!updating) editing = null },
            title = { Text("메시지 수정") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(content, { if (it.length <= 255) content = it }, enabled = !updating)
                    mutationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !updating, onClick = { editing = null }) { Text("취소") } },
            confirmButton = {
                TextButton(enabled = !updating && content.isNotBlank(), onClick = {
                    if (!updating) scope.launch {
                        updating = true
                        mutationError = null
                        try {
                            val newBody = content.trim()
                            loadingMessages.withLock {
                                api.editChatMessage(message.id, newBody)
                                messages[message.id]?.let { current ->
                                    messages[message.id] = current.copy(body = newBody, edited = true, editedByAdmin = isAdmin)
                                }
                            }
                            editing = null
                        } catch (exception: Exception) {
                            mutationError = exception.requestError("메시지를 수정하지 못했습니다", onUnauthorized)
                        } finally {
                            updating = false
                        }
                    }
                }) { Text("저장") }
            },
        )
    }

    deleting?.let { (message, forEveryone) ->
        AlertDialog(
            onDismissRequest = { if (!updating) deleting = null },
            title = { Text(if (forEveryone) "모두에게서 삭제할까요?" else "내 대화에서 숨길까요?") },
            text = mutationError?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(enabled = !updating, onClick = { deleting = null }) { Text("취소") } },
            confirmButton = {
                TextButton(enabled = !updating, onClick = {
                    if (!updating) scope.launch {
                        updating = true
                        mutationError = null
                        try {
                            loadingMessages.withLock {
                                api.deleteChatMessage(message.id, forEveryone)
                                if (forEveryone) {
                                    messages[message.id]?.let { current ->
                                        val body = if (isAdmin) "관리자에 의해 삭제된 메시지입니다" else "삭제된 메시지입니다"
                                        messages[message.id] = current.copy(body = body, deleted = true, images = emptyList())
                                    }
                                } else {
                                    messages.remove(message.id)
                                }
                            }
                            deleting = null
                        } catch (exception: Exception) {
                            mutationError = exception.requestError("메시지를 삭제하지 못했습니다", onUnauthorized)
                        } finally {
                            updating = false
                        }
                    }
                }) { Text("삭제") }
            },
        )
    }
}

private class ChatServerClock(private val baseline: Instant, private val receivedAt: TimeMark) {
    fun now(): Instant = baseline + receivedAt.elapsedNow()
}

private val chatMessageOrder = compareByDescending<ChatMessage> { it.registeredAt }.thenByDescending { it.id }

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
        IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "채팅방 검색") }
        IconButton(onClick = onDetails) { Icon(Icons.Outlined.Menu, "채팅방 상세") }
    }
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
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
                    if (message.images.isEmpty()) Text(message.body)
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
                DropdownMenuItem(text = { Text("인용 답장") }, onClick = { menuOpen = false; onQuote() })
                DropdownMenuItem(text = { Text("할 일로 저장") }, onClick = { menuOpen = false; onSaveTask() })
                if (actions.canEdit) {
                    DropdownMenuItem(text = { Text("수정") }, onClick = { menuOpen = false; onEdit() })
                }
                DropdownMenuItem(text = { Text("나에게서 삭제") }, onClick = { menuOpen = false; onDelete(false) })
                if (actions.canDeleteForEveryone) {
                    DropdownMenuItem(text = { Text("모두에게서 삭제") }, onClick = { menuOpen = false; onDelete(true) })
                }
                if (onReport != null) DropdownMenuItem(text = { Text("신고") }, onClick = { menuOpen = false; onReport() })
            }
        }
    }
}

private fun RemoteChatMessage.toChatMessage(email: String?, imageUrls: List<String> = emptyList()) = ChatMessage(
    id = id,
    sender = member?.name.orEmpty(),
    body = message,
    time = registerTime.substringAfter('T', "").take(5),
    mine = email != null && member?.email == email,
    edited = edited,
    deleted = status == "DELETED_FOR_ALL",
    registeredAt = registerTime,
    type = type,
    images = (list + imageUrls).distinct().map { it.absoluteServerUrl() },
    replyToId = replyToId,
    censored = censored,
    editedByAdmin = editedByAdmin,
    author = member,
)
