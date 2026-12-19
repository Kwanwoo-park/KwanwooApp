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
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class ChatSession(
    private val api: KwanwooApi,
    email: String?,
    val composer: ChatComposer,
) {
    private val roomId = composer.roomId
    val history = ChatHistory(api, roomId, email, ::confirmOwn)
    private val attachments = composer.attachments
    val photos get() = attachments.photos
    private var send by mutableStateOf<ChatSender?>(null)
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
    val waiting get() = api.offline?.outbox.orEmpty().filter { it.roomId == roomId }
    val queuing get() = !connected || waiting.isNotEmpty()
    val canSend get() = !sending && if (queuing)
        api.chatClient.available && api.offline?.owner != null && photos.isEmpty() && composer.value.text.trim().length in 1..255
        else photos.isNotEmpty() || composer.value.text.isNotBlank()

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
        if (composer.confirm(id)) actionError = null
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

    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    fun sendDraft(
        scope: CoroutineScope,
        onUnauthorized: () -> Unit,
        onSuspended: (String) -> Unit,
        onSent: () -> Unit,
    ) {
        if (!canSend) return
        if (queuing) {
            val value = composer.value
            val text = value.text.trim()
            val id = value.pending?.takeIf { it.original == text && it.request.replyToId == value.replyId }?.request?.id
                ?: kotlin.uuid.Uuid.random().toString()
            if (api.offline?.enqueue(com.kwanwoo.app.data.PendingText(id, roomId, text, value.replyId)) == true) {
                composer.clear()
                actionError = null
            } else actionError = "전송 대기 중인 메시지를 확인하세요. 최대 50개까지 가능합니다."
            return
        }
        sending = true
        actionError = null
        sendJob = scope.launch {
            var sentId: String? = null
            try {
                val request = composer.prepare(api)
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
