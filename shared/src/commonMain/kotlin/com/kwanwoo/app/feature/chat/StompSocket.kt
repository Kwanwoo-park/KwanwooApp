package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.studyHost
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val CHAT_LIMIT_QUEUE = "/user/queue/request-limit"
private const val LIMITS = "limits"

// Each room or call has a dedicated STOMP connection. Only the send budget is shared.
internal class StompSocket(
    incoming: ReceiveChannel<Frame>,
    val window: ChatSendWindow,
    val supportsLimits: Boolean,
    val sendFrame: suspend (String) -> Unit,
) {
    private val reader = StompReader(incoming)

    suspend fun connect(subscription: String, path: String, failure: String) {
        sendFrame(stompFrame("CONNECT", mapOf("accept-version" to "1.2", "host" to studyHost)))
        if (withTimeoutOrNull(10_000) { reader.nextFrame()?.command } != "CONNECTED") {
            throw ApiException(failure)
        }
        subscribe(subscription, path)
        if (supportsLimits) subscribe(LIMITS, CHAT_LIMIT_QUEUE)
    }

    private suspend fun subscribe(id: String, path: String) {
        sendFrame(stompFrame("SUBSCRIBE", mapOf("id" to id, "destination" to path, "ack" to "auto")))
    }

    suspend fun nextMessage(
        destination: String,
        failure: String,
        onLimit: (ChatLimitNotice) -> Unit,
    ): StompFrame? {
        while (true) {
            val frame = reader.nextFrame() ?: return null
            when (frame.command) {
                "ERROR" -> throw ApiException(failure)
                "MESSAGE" -> {
                    if (frame.subscription != LIMITS) return frame
                    val notice = frame.chatLimitNotice(destination) ?: continue
                    window.pause(notice.retryAfter)
                    onLimit(notice)
                }
            }
        }
    }
}

private val noticeJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

@Serializable
internal data class ChatLimitNotice(val destination: String, val message: String, val retryAfter: Int)

internal fun StompFrame.chatLimitNotice(destination: String): ChatLimitNotice? {
    if (command != "MESSAGE" || subscription != LIMITS) return null
    return runCatching { noticeJson.decodeFromString<ChatLimitNotice>(body) }.getOrNull()
        ?.takeIf { it.destination == destination && it.retryAfter > 0 }
}

internal fun stompSend(destination: String, json: String) =
    stompFrame("SEND", mapOf("destination" to destination), json)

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
