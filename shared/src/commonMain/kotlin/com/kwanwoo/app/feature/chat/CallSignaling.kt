package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.TimeSource
import kotlin.uuid.Uuid

private const val SIGNAL_PATH = "/api/audio/signal"
private const val SIGNAL_QUEUE = "/user/queue/audio-call"
private const val CALL_SUBSCRIPTION = "calls"
private val signalJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

@Serializable
internal data class JoinedPeer(val email: String, val name: String? = null)

// The server uses the same STOMP endpoint for voice and video, including group calls.
@Serializable
internal data class CallSignal(
    val roomId: String, val callId: String, val type: String,
    val video: Boolean? = null, val targetEmail: String? = null,
    val senderEmail: String? = null, val senderName: String? = null,
    val sdp: String? = null, val candidate: String? = null, val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null, val error: String? = null,
    val joined: List<JoinedPeer>? = null,
) {
    // The recovery credential stays out of data class copies, logs and peer messages.
    fun frame(resumeKey: String? = null): String {
        val json = signalJson.encodeToJsonElement(this).jsonObject
        val body = if (resumeKey != null && type in setOf("CALL", "ACCEPT", "RESUME", "JOIN", "TAKEOVER")) {
            JsonObject(json + ("resumeKey" to JsonPrimitive(resumeKey)))
        } else json
        return stompSend(SIGNAL_PATH, body.toString())
    }
    fun sameCall(other: CallSignal) = roomId == other.roomId && callId == other.callId
    fun control(command: String) = CallSignal(roomId, callId, command)

    val terminalReason: String? get() = when {
        !error.isNullOrBlank() -> error.takeIf { targetEmail == null }
        type == "TRANSFERRED" -> "다른 기기에서 통화를 이어받았습니다."
        type == "HANGUP" -> "통화가 종료되었습니다."
        type == "REJECT" -> "상대방이 통화를 거절했습니다."
        type == "DISCONNECTED" -> "상대방의 연결이 끊어졌습니다."
        type == "ADMIN_TERMINATED" -> "관리자가 통화를 종료했습니다."
        else -> null
    }
}

internal fun StompFrame.callSignal(): CallSignal? {
    if (command != "MESSAGE" || subscription != CALL_SUBSCRIPTION) return null
    return runCatching { signalJson.decodeFromString<CallSignal>(body) }.getOrNull()
}

internal fun CallSignal.matchesInvite(call: IncomingCall?) =
    call != null && roomId == call.roomId && callId == call.callId && video == call.video

@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
internal fun newResumeKey() = Uuid.random().toHexString() + Uuid.random().toHexString()

internal suspend fun KwanwooApi.signalCall(
    start: CallSignal, events: SendChannel<CallEvent>, outgoing: ReceiveChannel<CallSignal>,
    connected: () -> Boolean,
) {
    val window = chatSendWindow
    val limits = hasChatLimitQueue()
    val key = newResumeKey()
    recoverCall(start, connected, { events.trySend(CallEvent.Recovering) }) { request, resumed ->
        // Isolate each socket failure from the live media session and keep Ktor open for local HANGUP.
        supervisorScope {
            val callScope = this
            withContext(NonCancellable) {
                withChatSocket {
                    val socket = StompSocket(incoming, window, limits) { send(it) }
                    callScope.async {
                        socket.exchangeCall(request, events, outgoing, { loadIncomingCall(start.roomId) }, key, resumed) {
                            flush()
                            close(CloseReason(CloseReason.Codes.NORMAL, ""))
                            withTimeoutOrNull(500) { closeReason.await() }
                        }
                    }.await()
                }
            }
        }
    }
}

// The server holds an established participant for ten seconds after losing the socket.
// Only a confirmed RESUMED grants another recovery window. Never redial CALL or ACCEPT.
internal suspend fun recoverCall(
    start: CallSignal,
    connected: () -> Boolean,
    recovering: () -> Unit,
    clock: TimeSource = TimeSource.Monotonic,
    exchange: suspend (CallSignal, () -> Unit) -> Unit,
) {
    var lostAt: kotlin.time.TimeMark? = null
    var request = start
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            exchange(request) { lostAt = null }
            return
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            // A transport may cancel its own child job even though the call is still active.
            val failure = if (e is CancellationException) ApiException("통화 서버와 연결이 끊어졌습니다.") else e
            if (!connected() || (failure is ApiException && failure.statusCode != null && failure.statusCode < 500)) throw failure
            if (lostAt == null) {
                lostAt = clock.markNow()
                recovering()
            }
            delay(750)
            if (checkNotNull(lostAt).elapsedNow().inWholeMilliseconds >= 9_500) throw failure
            request = start.control("RESUME")
        }
    }
}

internal suspend fun StompSocket.exchangeCall(
    start: CallSignal,
    events: SendChannel<CallEvent>,
    outgoing: ReceiveChannel<CallSignal>,
    invitation: suspend () -> IncomingCall?,
    resumeKey: String? = null,
    onResumed: () -> Unit = {},
    finish: suspend () -> Unit,
) {
    connect(CALL_SUBSCRIPTION, SIGNAL_QUEUE, "통화 서버에 연결하지 못했습니다.")
    window.awaitSlot()
    // The user might have accepted on another device while the permission prompt was visible.
    if (start.type == "ACCEPT" && !start.matchesInvite(invitation())) {
        throw ApiException("이미 종료되었거나 다른 기기에서 받은 통화입니다.")
    }
    sendFrame(start.frame(resumeKey))
    var leave = true
    try {
        if (start.type == "RESUME") {
            // Do not forward queued SDP/ICE until ownership has moved to this socket.
            val response = withTimeoutOrNull(3_000) { nextSignal(start) }
                ?: throw ApiException("통화 복구 응답이 지연되고 있습니다.")
            if (response.terminalReason != null) {
                leave = false
                events.send(CallEvent.Received(response))
                return
            }
            if (response.type != "RESUMED" || response.joined == null) throw ApiException("통화 복구에 실패했습니다.")
            onResumed()
            events.send(CallEvent.Received(response))
        } else events.send(CallEvent.Started)
        coroutineScope {
            val writer = launch {
                for (signal in outgoing) sendSignal(signal)
            }
            try {
                while (true) {
                    val signal = nextSignal(start)
                    leave = signal.terminalReason == null
                    events.send(CallEvent.Received(signal))
                    if (!leave) break
                }
            } finally {
                writer.cancel()
            }
        }
    } catch (e: Exception) {
        // A lost connection must leave the server's recovery window intact.
        leave = !currentCoroutineContext().isActive || (e is ApiException && e.statusCode == 429)
        throw e
    } finally {
        if (leave) withContext(NonCancellable) {
            withTimeoutOrNull(2_600) {
                runCatching {
                    sendSignal(start.control("HANGUP"))
                    finish()
                }
            }
        }
    }
}

private suspend fun StompSocket.sendSignal(signal: CallSignal) {
    window.awaitSlot()
    sendFrame(signal.frame())
}

private suspend fun StompSocket.nextSignal(start: CallSignal): CallSignal {
    val disconnected = "통화 서버와 연결이 끊어졌습니다."
    while (true) {
        val frame = nextMessage(SIGNAL_PATH, disconnected) { notice ->
            throw ApiException(notice.message, 429, retryAfterSeconds = notice.retryAfter)
        } ?: throw ApiException(disconnected)
        val signal = frame.callSignal() ?: continue
        if (start.sameCall(signal)) return signal
    }
}
