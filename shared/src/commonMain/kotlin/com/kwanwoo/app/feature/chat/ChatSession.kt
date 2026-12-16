package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.PhotoSelection
import com.kwanwoo.app.core.storage.uploadChatPhotos
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.SendChatMessageRequest
import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.ui.requestError
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class ChatSession(
    private val api: KwanwooApi,
    private val roomId: String,
    email: String?,
    private val composer: ChatComposer,
) {
    val history = ChatHistory(api, roomId, email, ::confirmOwn)
    private val attachments = composer.attachments
    val photos get() = attachments.photos
    private var send by mutableStateOf<(suspend (SendChatMessageRequest) -> Unit)?>(null)
    private var sendJob: Job? = null
    var sending by mutableStateOf(false)
        private set
    var loadingOlder by mutableStateOf(false)
        private set
    var connectionError by mutableStateOf<String?>(null)
        private set
    var actionError by mutableStateOf<String?>(null)
        private set
    var retry by mutableIntStateOf(0)
        private set
    val connected get() = send != null
    val uploaded get() = attachments.uploadId != null
    val canSend get() = connected && !sending && (photos.isNotEmpty() || composer.value.text.isNotBlank())

    fun reconnect() {
        connectionError = null
        retry++
    }

    fun attach(selection: PhotoSelection) {
        if (sending) selection.photos.forEach(PhotoAttachment::discard)
        else attachments.attach(selection.photos)
        actionError = selection.error
    }

    fun clearPhotos() = attachments.clear()

    private fun confirmOwn(id: String) {
        if (composer.confirm(id)) {
            actionError = null
        } else if (attachments.uploadId == id) {
            clearPhotos()
            actionError = null
        }
    }

    suspend fun loadOlder(page: Int, onUnauthorized: () -> Unit) {
        if (loadingOlder) return
        loadingOlder = true
        actionError = null
        try {
            history.loadOlder(page)
        } catch (exception: Exception) {
            actionError = exception.requestError("이전 메시지를 불러오지 못했습니다", onUnauthorized)
        } finally {
            loadingOlder = false
        }
    }

    private suspend fun prepare(): SendChatMessageRequest {
        if (photos.isNotEmpty()) {
            val id = attachments.uploadId ?: api.uploadChatPhotos(roomId, photos.toList()).also(attachments::uploaded)
            return SendChatMessageRequest(
                id = id,
                message = "사진을 보냈습니다",
                type = "IMAGE",
                roomId = roomId,
            )
        }
        val draft = composer.value
        val prepared = api.prepareChatText(roomId, draft.text, draft.replyId, draft.pending)
        composer.update(composer.value.copy(pending = prepared))
        return prepared.request
    }

    fun sendDraft(
        scope: CoroutineScope,
        onUnauthorized: () -> Unit,
        onSuspended: (String) -> Unit,
        onSent: () -> Unit,
    ) {
        if (!canSend) return
        sending = true
        actionError = null
        sendJob = scope.launch {
            var sentId: String? = null
            try {
                val request = prepare()
                // Uploads can finish after a reconnect, so use the current connection here.
                val transmit = send ?: throw ApiException("채팅에 다시 연결한 뒤 전송해 주세요")
                sentId = request.id
                transmit(request)
                val receipt = api.confirmChatMessage(request) {
                    snapshotFlow { history.messages[request.id]?.mine == true }.first { it }
                }
                if (receipt != null) history.confirm(receipt)
                onSent()
            } catch (exception: ChatAccountSuspended) {
                onSuspended(exception.message.orEmpty())
            } catch (exception: Exception) {
                val error = exception.requestError("메시지를 보내지 못했습니다. 다시 시도해 주세요.", onUnauthorized)
                if (sentId?.let(history.messages::get)?.mine != true) actionError = error
            } finally {
                sending = false
            }
        }
    }

    suspend fun connect(presence: ChatPresence, onUnauthorized: () -> Unit, onIncoming: (Int) -> Unit) {
        var backoff = RECONNECT_DELAY_MS
        while (true) {
            try {
                val lastSeen = history.ordered.firstOrNull()?.id
                val latestId = history.loadLatest(onIncoming)
                presence.pageLoaded.complete(Unit)
                api.observeChat(
                    roomId,
                    onReady = { sendFrame ->
                        history.catchUpAfter(lastSeen ?: latestId, onIncoming)
                        send = sendFrame
                        connectionError = null
                        backoff = RECONNECT_DELAY_MS
                        history.activity.reconnected()
                    },
                    onEvent = { history.receive(it, onIncoming) },
                    onSendLimited = { message ->
                        sendJob?.cancel()
                        actionError = message
                    },
                )
                connectionError = "채팅 연결이 끊겼습니다. 다시 연결 중입니다."
            } catch (exception: Exception) {
                connectionError = exception.requestError("채팅에 연결하지 못했습니다", onUnauthorized)
                if (exception is ApiException && exception.statusCode in setOf(401, 403, 404)) break
                backoff = exception.retryDelayMillis(backoff)
            } finally {
                send = null
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(15_000)
        }
    }
}

// The read boundary and server clock are sampled again when the app returns to this room.
internal class ChatPresence {
    val pageLoaded = CompletableDeferred<Unit>()
    private val readSignals = Channel<Unit>(Channel.CONFLATED)
    private var serverClock by mutableStateOf<ChatServerClock?>(null)

    fun serverNow(): Instant? = serverClock?.now()

    private var lastVisible: String? = null

    fun markRead(id: String?) {
        if (lastVisible == id) return
        lastVisible = id
        readSignals.trySend(Unit)
    }

    suspend fun track(api: KwanwooApi, roomId: String, onUnauthorized: () -> Unit) {
        pageLoaded.await()
        var activated = false
        var sampledClock = false
        try {
            while (true) {
                var wait = 60_000L
                try {
                    api.setChatPresence(roomId, active = true, through = lastVisible)
                    activated = true
                    if (!sampledClock) {
                        val markedAt = TimeSource.Monotonic.markNow()
                        val sample = api.loadChatPage(roomId, limit = 1).serverTime?.let(::serverLocalTime)
                        if (sample != null && markedAt.elapsedNow() < 2.seconds) serverClock = ChatServerClock(sample, markedAt)
                        sampledClock = true
                    }
                } catch (exception: Exception) {
                    exception.requestError("채팅방 접속 상태를 갱신하지 못했습니다", onUnauthorized)
                    if (exception is ApiException && exception.statusCode in setOf(401, 403, 404)) break
                    wait = exception.retryDelayMillis(wait)
                    delay(wait)
                    continue
                }
                // Coalesce new messages and scrolls into one read update every two seconds at most.
                delay(2_000)
                withTimeoutOrNull(wait - 2_000) { readSignals.receive() }
            }
        } finally {
            if (activated) withContext(NonCancellable) {
                withTimeoutOrNull(3_000) { runCatching { api.setChatPresence(roomId, active = false) } }
            }
        }
    }
}

private class ChatServerClock(private val baseline: Instant, private val receivedAt: TimeMark) {
    fun now(): Instant = baseline + receivedAt.elapsedNow()
}
