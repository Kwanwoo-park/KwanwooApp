package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.ui.requestError
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
