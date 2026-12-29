package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.websocket.send
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal expect val chatPlatform: String
internal expect val chatOS: String
@Composable internal expect fun ApplyChatBadge(count: Int?)
internal const val CHAT_VERSION = "1.0"

@Serializable internal data class ClientEvent(
    val cursor: Long = 0, val roomId: String = "", val action: String, val id: String? = null,
    val actor: String? = null, val mine: Boolean = false,
)
@Serializable internal data class ChangePage(
    val nextCursor: Long, val hasMore: Boolean, val reset: Boolean, val events: List<ClientEvent>,
)
@Serializable internal data class ChatDevice(
    val id: String, val label: String, val platform: String, val os: String, val version: String,
    val messages: Boolean, val calls: Boolean, val online: Boolean, val current: Boolean,
)
@Serializable private data class Registration(
    val os: String, val version: String, val label: String?, val messages: Boolean?, val calls: Boolean?, val online: Boolean?,
)
@Serializable internal data class CloudDraft(val content: String, val revision: Long)
@Serializable internal data class ActiveCall(val id: String, val video: Boolean, val takeover: Boolean, val joined: List<String>)
@Serializable internal data class CloudCall(
    val id: String, val roomId: String, val video: Boolean, val outgoing: Boolean, val outcome: String, val startedAt: Long,
    val answeredAt: Long? = null, val endedAt: Long? = null, val recoveries: Int = 0, val transfers: Int = 0,
    val rttMs: Int? = null, val lossPercent: Double? = null,
)
@Serializable internal data class ChatRelease(val latest: String, val minimum: String, val url: String, val notes: String, val maintenance: String) {
    val notice: String get() = listOf(maintenance, when {
        newer(minimum) -> "필수 업데이트 " + minimum
        newer(latest) -> "새 버전 " + latest
        else -> ""
    }).filter { it.isNotBlank() }.joinToString(" · ")
}

internal fun newer(candidate: String, current: String = CHAT_VERSION): Boolean {
    val a = candidate.split('.').map { it.toIntOrNull() ?: return false }
    val b = current.split('.').map { it.toIntOrNull() ?: return false }
    repeat(maxOf(a.size, b.size)) {
        val diff = (a.getOrNull(it) ?: 0).compareTo(b.getOrNull(it) ?: 0)
        if (diff != 0) return diff > 0
    }
    return false
}

internal class ChatClient(private val api: KwanwooApi) {
    var devices by mutableStateOf(emptyList<ChatDevice>())
        private set
    val current get() = devices.firstOrNull { it.current }
    var release by mutableStateOf<ChatRelease?>(null)
    var unread by mutableStateOf<Int?>(null)
    var available by mutableStateOf(false)
        private set
    var connected by mutableStateOf(false)
        private set
    val changes = MutableSharedFlow<ClientEvent>(extraBufferCapacity = 64)
    var reaction by mutableStateOf<Pair<String, Long>?>(null)
    val blocked = mutableStateMapOf<String, String>()
    var transmitting by mutableStateOf<String?>(null)
        private set
    private var owner: Long? = null
    private val json = Json { ignoreUnknownKeys = true }
    private var registerVersion = 0

    suspend fun register(settings: ChatDevice? = null) {
        val request = Registration(chatOS, CHAT_VERSION, settings?.label, settings?.messages, settings?.calls, settings?.online)
        val tag = ++registerVersion
        val result = api.authorizedRequest("/api/chat/client/devices", HttpMethod.Put) {
            setBody(request)
        }.body<List<ChatDevice>>()
        if (registerVersion == tag) devices = result
    }

    suspend fun listen(
        member: Long, taken: (String) -> Unit, refresh: () -> Unit, left: (String) -> Unit,
    ) = coroutineScope {
        if (owner != member) {
            devices = emptyList()
            release = null
            available = false
            unread = null
            blocked.clear()
            owner = member
        }
        if (!runCatching { api.supports(MobileFeature.CHAT_CLIENTS) }.getOrDefault(false)) return@coroutineScope
        available = true
        launch {
            while (isActive) {
                val store = api.offline?.takeIf { it.owner == member }
                val row = store?.outbox?.groupBy { it.roomId }?.values?.map { it.first() }
                    ?.firstOrNull { it.id !in blocked }
                if (row == null || !connected) { delay(2_000); continue }
                transmitting = row.id
                try {
                    api.authorizedPost("/api/chat/message/outbox", row)
                    store.discard(row.id)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val status = (e as? com.kwanwoo.app.core.network.ApiException)?.statusCode
                    if (status != null && status in 400..499 && status !in setOf(408,429,401)) blocked[row.id] = "전송 실패"
                    else delay(12_000)
                } finally { transmitting = null }
                delay(1_500)
            }
        }
        val wake = Channel<Unit>(Channel.CONFLATED)
        launch {
            var count = 0
            while (isActive) {
                runCatching { register() }
                if (count++ % 10 == 0) runCatching { release = api.authorizedGet("/api/chat/client/release").body() }
                wake.trySend(Unit)
                delay(45_000)
            }
        }
        launch {
            var after = api.offline?.cursor(member)
            for (ignored in wake) {
                try {
                    var dirty = false
                    do {
                        val page = api.authorizedGet("/api/chat/sync", after?.let { mapOf("cursor" to it.toString()) } ?: emptyMap()).body<ChangePage>()
                        if (page.reset) changes.emit(ClientEvent(action = "RESET"))
                        val invalidate = mutableSetOf<String>()
                        for (event in page.events) {
                            if (event.action in setOf("LEFT","HIDDEN","DELETED_FOR_ALL","UPDATED")) invalidate += "chat:" + event.roomId
                            // Membership changes have no message ID and must also reach a room behind an overlay.
                            if (event.action == "LEFT" && event.mine) left(event.roomId)
                            if (event.action == "REACTION" && event.id != null) reaction = event.id to event.cursor
                            changes.emit(event)
                        }
                        dirty = dirty || page.reset || page.events.isNotEmpty()
                        api.offline?.advance(member, page.nextCursor, invalidate, page.reset)
                        after = page.nextCursor
                    } while (page.hasMore)
                    if (dirty) refresh()
                    if (dirty || unread == null) {
                        unread = api.authorizedGet("/api/chat/client/badge").body<Map<String, Int>>()["unread"]
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { delay(5_000); wake.trySend(Unit) }
            }
        }
        while (isActive) {
            try {
                val window = api.chatSendWindow
                api.withChatSocket {
                    val ws = StompSocket(incoming, window, false) { send(it) }
                    ws.connect("updates", "/user/queue/chat-events", "동기화 연결 오류")
                    connected = true
                    wake.trySend(Unit)
                    while (true) {
                        val frame = ws.nextMessage("", "변경 내역 연결 오류") {} ?: break
                        if (frame.subscription != "updates") continue
                        val event = runCatching { json.decodeFromString<ClientEvent>(frame.body) }.getOrNull() ?: continue
                        if (event.action == "CALL_TAKEN") event.id?.let(taken)
                        if (event.cursor == 0L) changes.emit(event) else wake.trySend(Unit)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* HTTP catch-up continues while disconnected. */ }
            finally { connected = false }
            delay(RECONNECT_DELAY_MS * 2)
        }
    }
}
