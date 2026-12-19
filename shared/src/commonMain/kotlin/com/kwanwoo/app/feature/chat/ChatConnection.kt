package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.SendChatMessageRequest
import io.ktor.websocket.send
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

private const val CHAT_SEND = "/api/chat/message/send"
private const val ROOM_SUBSCRIPTION = "room"
internal const val RECONNECT_DELAY_MS = 6_100L // At most ten connection attempts per minute.

internal typealias ChatSender = suspend (SendChatMessageRequest) -> Unit

internal suspend fun KwanwooApi.observeChat(
    roomId: String,
    onReady: suspend (ChatSender) -> Unit,
    onEvent: suspend (ChatRoomEvent) -> Unit,
    onSendLimited: (String) -> Unit,
) {
    require(roomIdentifier.matches(roomId))
    val limits = hasChatLimitQueue()
    val window = chatSendWindow
    withChatSocket {
        val socket = StompSocket(incoming, window, limits) { send(it) }
        socket.observeRoom(roomId, onReady, onEvent, onSendLimited)
    }
}

internal suspend fun StompSocket.observeRoom(
    roomId: String,
    onReady: suspend (ChatSender) -> Unit,
    onEvent: suspend (ChatRoomEvent) -> Unit,
    onSendLimited: (String) -> Unit,
) {
    connect(ROOM_SUBSCRIPTION, "/sub/chat/room/$roomId", "채팅 연결을 시작하지 못했습니다")
    onReady { message ->
        if (supportsLimits) window.reserve()
        sendFrame(stompSend(CHAT_SEND, Json.encodeToString(message)))
    }
    while (true) {
        val frame = nextMessage(CHAT_SEND, "채팅 연결을 사용할 수 없습니다") { onSendLimited(it.message) } ?: return
        frame.roomEvent(roomId)?.let { onEvent(it) }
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
    if (command != "MESSAGE" || subscription != ROOM_SUBSCRIPTION) return null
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
