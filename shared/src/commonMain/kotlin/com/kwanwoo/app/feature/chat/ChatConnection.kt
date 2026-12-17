package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.studyHost
import com.kwanwoo.app.data.ChatMemberRequest
import com.kwanwoo.app.data.ChatMessageLoadResponse
import com.kwanwoo.app.data.ChatRoomCreateResponse
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatImage
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.data.SendChatMessageRequest
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlin.time.TimeSource
import kotlin.uuid.Uuid
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

internal const val CHAT_LIMIT_QUEUE = "/user/queue/request-limit"
private const val CHAT_SEND = "/api/chat/message/send"
internal const val RECONNECT_DELAY_MS = 6_100L // At most ten connection attempts per minute.
internal const val CENSORED_CHAT_TEXT = "<부적절한 내용이 포함되어 검열되었습니다>"
internal class ChatAccountSuspended : Exception("금칙어 사용으로 계정이 정지되었습니다.")

@Serializable
internal data class ChatTextDraft(val original: String, val request: SendChatMessageRequest)

internal suspend fun KwanwooApi.prepareChatText(
    roomId: String, text: String, replyToId: String?, previous: ChatTextDraft?,
): ChatTextDraft {
    val original = text.trim()
    if (original.length !in 1..255) throw ApiException("메시지를 1~255자로 입력해 주세요.")
    if (previous != null && previous.original == original &&
        previous.request.roomId == roomId && previous.request.replyToId == replyToId) return previous
    val checked = checkChatText(original)
    return ChatTextDraft(original, SendChatMessageRequest(Uuid.random().toString(), checked, "TALK", roomId, replyToId))
}

internal class ChatSendWindow(clock: TimeSource = TimeSource.Monotonic) {
    private val start = clock.markNow()
    private val sent = ArrayDeque<Long>()
    private val mutex = Mutex()
    private var blockedUntil = 0L

    suspend fun reserve() = mutex.withLock {
        val now = start.elapsedNow().inWholeMilliseconds
        // Use the same margins as the web client at the edges of the server's sliding windows.
        while (sent.isNotEmpty() && now - sent.first() >= 60_050) sent.removeFirst()
        val burstEnds = if (sent.size >= 5) sent[sent.size - 5] + 1_010 else 0L
        val minuteEnds = if (sent.size >= 120) sent.first() + 60_050 else 0L
        val wait = maxOf(burstEnds, minuteEnds, blockedUntil) - now
        if (wait > 0) {
            val seconds = ((wait + 999) / 1_000).toInt()
            throw ApiException("${seconds}초 후 다시 전송해 주세요.", 429, retryAfterSeconds = seconds)
        }
        sent.addLast(now)
    }

    suspend fun pause(seconds: Int) = mutex.withLock {
        blockedUntil = maxOf(blockedUntil, start.elapsedNow().inWholeMilliseconds + seconds * 1_000L)
    }
}

internal suspend fun KwanwooApi.loadChatPage(roomId: String, cursor: Int = 0, limit: Int = 50, before: String? = null): ChatMessageLoadResponse =
    authorizedRequest(if (cursor == 0) "/api/chat/load" else "/api/chat/previous/load", retryBurst = true) {
        parameter("roomId", roomId)
        parameter("cursor", cursor)
        if (before != null) parameter("before", before)
        parameter("limit", limit)
    }.body()

internal suspend fun KwanwooApi.loadMissedChat(roomId: String, after: String): ChatMessageLoadResponse =
    authorizedRequest("/api/chat/missed", retryBurst = true) {
        parameter("roomId", roomId)
        parameter("after", after)
    }.body()

internal suspend fun KwanwooApi.createDirectChat(email: String): RemoteChatRoom =
    authorizedPost("/api/chat/create", ChatMemberRequest(email)).body<ChatRoomCreateResponse>().room

@Serializable
internal data class ChatMessageReference(
    val message: RemoteChatMessage,
    val img: Map<String, List<RemoteChatImage>> = emptyMap(),
)

internal suspend fun KwanwooApi.loadChatReference(roomId: String, messageId: String): ChatMessageReference =
    authorizedRequest("/api/chat/message/$messageId/reference") { parameter("roomId", roomId) }.body()

internal suspend fun KwanwooApi.setChatPresence(roomId: String, active: Boolean, through: String? = null) {
    val state = if (active) "active" else "inactive"
    authorizedRequest("/api/chat/presence/$state", HttpMethod.Post) {
        parameter("roomId", roomId)
        if (active && through != null) parameter("through", through)
    }
}

@Serializable
private data class ChatEditRequest(val message: String)

internal suspend fun KwanwooApi.editChatMessage(id: String, message: String) {
    authorizedRequest("/api/chat/message/$id", HttpMethod.Patch) { setBody(ChatEditRequest(message)) }
}

internal suspend fun KwanwooApi.deleteChatMessage(id: String, forEveryone: Boolean) {
    authorizedRequest("/api/chat/message/$id", HttpMethod.Delete) {
        parameter("scope", if (forEveryone) "ALL" else "ME")
    }
}

internal suspend fun KwanwooApi.confirmChatMessage(
    request: SendChatMessageRequest, awaitBroadcast: suspend () -> Unit,
): RemoteChatMessage? {
    // The room broadcast is sent after the database commit. Only a missing echo needs a receipt.
    if (withTimeoutOrNull(8_000) { awaitBroadcast(); true } == true) return null
    if (!supports(MobileFeature.CHAT_RECEIPT)) {
        throw ApiException("메시지 저장을 확인하지 못했습니다. 같은 메시지를 다시 보낼 수 있습니다.")
    }
    return try {
        val saved = authorizedRequest("/api/chat/message/${request.id}/receipt") {
            parameter("roomId", request.roomId)
        }.body<RemoteChatMessage>()
        if (saved.id != request.id) throw ApiException("전송한 메시지의 저장 여부를 확인하지 못했습니다.")
        saved
    } catch (exception: ApiException) {
        if (exception.statusCode != 404) throw exception
        throw ApiException("메시지 저장을 확인하지 못했습니다. 같은 메시지를 다시 보낼 수 있습니다.")
    }
}

internal suspend fun KwanwooApi.observeChat(
    roomId: String,
    onReady: suspend (suspend (SendChatMessageRequest) -> Unit) -> Unit,
    onEvent: suspend (ChatRoomEvent) -> Unit,
    onSendLimited: (String) -> Unit,
) {
    require(roomId.matches(Regex("[a-zA-Z0-9_-]{1,128}")))
    val limitNotices = hasChatLimitQueue()
    val window = chatSendWindow
    // Spring's SockJS endpoint also exposes a raw WebSocket transport.
    withChatSocket {
        val frames = StompReader(incoming)
        send(stompFrame("CONNECT", mapOf("accept-version" to "1.2", "host" to studyHost)))
        if (withTimeoutOrNull(10_000) { frames.nextFrame()?.command } != "CONNECTED") {
            throw ApiException("채팅 연결을 시작하지 못했습니다")
        }
        send(stompFrame("SUBSCRIBE", mapOf("id" to "room", "destination" to "/sub/chat/room/$roomId", "ack" to "auto")))
        if (limitNotices) send(stompFrame("SUBSCRIBE", mapOf("id" to "limits", "destination" to CHAT_LIMIT_QUEUE, "ack" to "auto")))
        onReady { message ->
            if (limitNotices) window.reserve()
            send(stompFrame("SEND", mapOf("destination" to CHAT_SEND), Json.encodeToString(message)))
        }

        while (true) {
            val frame = frames.nextFrame() ?: break
            when (frame.command) {
                "MESSAGE" -> {
                    if (frame.subscription == "limits") {
                        val notice = frame.chatLimitNotice()
                        if (notice != null) {
                            window.pause(notice.retryAfter)
                            onSendLimited(notice.message)
                        }
                        continue
                    }
                    frame.roomEvent(roomId)?.let { onEvent(it) }
                }
                "ERROR" -> throw ApiException("채팅 연결을 사용할 수 없습니다")
            }
        }
    }
}

@Serializable
internal data class ChatMessageChange(
    val id: String,
    val action: String,
    val message: String? = null,
    val editedByAdmin: Boolean = false,
)

private val chatEventJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

internal sealed interface ChatRoomEvent {
    data class Posted(val message: RemoteChatMessage) : ChatRoomEvent
    data class Changed(val change: ChatMessageChange) : ChatRoomEvent
    data object PollUpdated : ChatRoomEvent
}

internal fun StompFrame.roomEvent(roomId: String): ChatRoomEvent? {
    if (command != "MESSAGE" || subscription != "room") return null
    return runCatching {
        val data = chatEventJson.parseToJsonElement(body) as? JsonObject ?: return null
        val room = (data["roomId"] as? JsonPrimitive)?.contentOrNull
        if (room != null && room != roomId) return null
        when ((data["action"] as? JsonPrimitive)?.contentOrNull) {
            "POLL_UPDATED" -> ChatRoomEvent.PollUpdated
            "UPDATED", "DELETED_FOR_ALL" -> ChatRoomEvent.Changed(chatEventJson.decodeFromJsonElement(data))
            null -> {
                val message = chatEventJson.decodeFromJsonElement<RemoteChatMessage>(data)
                if (message.id.isBlank() || message.registerTime.isBlank()) return null
                ChatRoomEvent.Posted(message)
            }
            else -> null
        }
    }.getOrNull()
}

@Serializable
internal data class ChatLimitNotice(val destination: String, val message: String, val retryAfter: Int)

internal fun StompFrame.chatLimitNotice(): ChatLimitNotice? {
    if (command != "MESSAGE" || subscription != "limits") return null
    return runCatching { chatEventJson.decodeFromString<ChatLimitNotice>(body) }.getOrNull()
        ?.takeIf { it.destination == CHAT_SEND && it.retryAfter > 0 }
}

internal fun stompFrame(command: String, headers: Map<String, String>, body: String? = null): String = buildString {
    append(command).append('\n')
    headers.forEach { (name, value) -> append(name).append(':').append(value).append('\n') }
    if (body != null) {
        append("content-type:application/json\n")
        append("content-length:").append(body.encodeToByteArray().size).append('\n')
    }
    append('\n')
    if (body != null) append(body)
    append('\u0000')
}

internal data class StompFrame(val command: String, val body: String, val subscription: String? = null)

private val stompHeaderEnd = Regex("\\r?\\n\\r?\\n")
private const val STOMP_BUFFER_LIMIT = 1_048_576

internal class StompReader(private val incoming: ReceiveChannel<Frame>) {
    private val buffer = StringBuilder()

    suspend fun nextFrame(): StompFrame? {
        while (true) {
            val frameEnd = buffer.indexOf('\u0000')
            if (frameEnd < 0) {
                val chunk = incoming.receiveCatching().getOrNull() ?: return null
                if (chunk !is Frame.Text) continue
                val text = chunk.readText()
                buffer.append(if (buffer.isEmpty()) text.trimStart('\r', '\n') else text)
                if (buffer.length > STOMP_BUFFER_LIMIT) throw ApiException("채팅 응답의 형식이 올바르지 않습니다")
                continue
            }

            val frame = buffer.substring(0, frameEnd).trimStart('\r', '\n')
            buffer.deleteRange(0, frameEnd + 1)
            val command = frame.substringBefore('\n').trimEnd('\r')
            if (command.isEmpty()) continue

            val headerEnd = stompHeaderEnd.find(frame)
            val body = headerEnd?.let { frame.substring(it.range.last + 1) }.orEmpty()
            val subscription = headerEnd?.let { end ->
                frame.substring(0, end.range.first).lineSequence().firstOrNull { it.startsWith("subscription:") }
                    ?.substringAfter(':')
            }
            return StompFrame(command, body, subscription)
        }
    }
}
