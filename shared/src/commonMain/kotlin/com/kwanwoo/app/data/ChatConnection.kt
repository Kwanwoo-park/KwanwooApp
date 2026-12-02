package com.kwanwoo.app.data

import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal suspend fun KwanwooApi.loadChatPage(roomId: String, cursor: Int = 0): ChatMessageLoadResponse =
    authorizedRequest(if (cursor == 0) "/api/chat/load" else "/api/chat/previous/load") {
        parameter("roomId", roomId)
        parameter("cursor", cursor)
        parameter("limit", 50)
    }.body()

internal suspend fun KwanwooApi.loadMissedChat(roomId: String, after: String): ChatMessageLoadResponse =
    authorizedRequest("/api/chat/missed") {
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

internal suspend fun KwanwooApi.setChatPresence(roomId: String, active: Boolean) {
    val state = if (active) "active" else "inactive"
    authorizedRequest("/api/chat/presence/$state", HttpMethod.Post) { parameter("roomId", roomId) }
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

internal suspend fun KwanwooApi.confirmChatMessage(request: SendChatMessageRequest): RemoteChatMessage {
    repeat(7) { attempt ->
        try {
            return authorizedRequest("/api/chat/message/${request.id}/receipt") {
                parameter("roomId", request.roomId)
            }.body()
        } catch (exception: ApiException) {
            if (exception.statusCode != 404) throw exception
        }
        delay(250L * (attempt + 1))
    }
    throw ApiException("메시지 저장을 확인하지 못했습니다. 같은 메시지를 다시 보낼 수 있습니다.")
}

internal suspend fun KwanwooApi.observeChat(
    roomId: String,
    onReady: suspend (suspend (SendChatMessageRequest) -> Unit) -> Unit,
    onMessage: suspend (ChatMessageChange?) -> Unit,
    onPollUpdated: () -> Unit = {},
) {
    require(roomId.matches(Regex("[a-zA-Z0-9_-]{1,128}")))
    // Spring's SockJS endpoint also exposes a raw WebSocket transport.
    withChatSocket {
        val frames = StompReader(incoming)
        send(stompFrame("CONNECT", mapOf("accept-version" to "1.2", "host" to Url(KwanwooApi.BASE_URL).host)))
        if (withTimeoutOrNull(10_000) { frames.nextFrame()?.command } != "CONNECTED") {
            throw ApiException("채팅 연결을 시작하지 못했습니다")
        }
        send(stompFrame("SUBSCRIBE", mapOf("id" to "room", "destination" to "/sub/chat/room/$roomId", "ack" to "auto")))
        onReady { message ->
            send(stompFrame("SEND", mapOf("destination" to "/api/chat/message/send"), Json.encodeToString(message)))
        }

        while (true) {
            val frame = frames.nextFrame() ?: break
            when (frame.command) {
                "MESSAGE" -> {
                    val change = runCatching { chatEventJson.decodeFromString<ChatMessageChange>(frame.body) }.getOrNull()
                    if (change?.action == "POLL_UPDATED") onPollUpdated()
                    else onMessage(change?.takeIf { it.id != null && (it.action == "UPDATED" || it.action == "DELETED_FOR_ALL") })
                }
                "ERROR" -> throw ApiException("채팅 연결을 사용할 수 없습니다")
            }
        }
    }
}

@Serializable
internal data class ChatMessageChange(
    val id: String? = null,
    val action: String? = null,
    val message: String? = null,
    val editedByAdmin: Boolean = false,
)

private val chatEventJson = Json { ignoreUnknownKeys = true }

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

internal data class StompFrame(val command: String, val body: String)

private val stompHeaderEnd = Regex("\\r?\\n\\r?\\n")

internal class StompReader(private val incoming: ReceiveChannel<Frame>) {
    private val buffer = StringBuilder()

    suspend fun nextFrame(): StompFrame? {
        while (true) {
            val end = buffer.indexOf('\u0000')
            if (end >= 0) {
                val frame = buffer.substring(0, end).trimStart('\r', '\n')
                val command = frame.substringBefore('\n').trimEnd('\r')
                buffer.deleteRange(0, end + 1)
                if (command.isNotEmpty()) {
                    val delimiter = stompHeaderEnd.find(frame)
                    val body = delimiter?.let { frame.substring(it.range.last + 1) }.orEmpty()
                    return StompFrame(command, body)
                }
            } else {
                val frame = incoming.receiveCatching().getOrNull() ?: return null
                if (frame is Frame.Text) {
                    val text = frame.readText()
                    buffer.append(if (buffer.isEmpty()) text.trimStart('\r', '\n') else text)
                }
                if (buffer.length > 1_048_576) throw ApiException("채팅 응답의 형식이 올바르지 않습니다")
            }
        }
    }
}
