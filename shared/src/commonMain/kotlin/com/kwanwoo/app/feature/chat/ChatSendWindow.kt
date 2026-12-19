package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Room messages and WebRTC signaling share the signed-in account's send budget.
internal class ChatSendWindow(clock: TimeSource = TimeSource.Monotonic) {
    private val start = clock.markNow()
    private val sent = ArrayDeque<Long>()
    private val mutex = Mutex()
    private var blockedUntil = 0L

    suspend fun reserve() {
        val seconds = tryReserve()
        if (seconds > 0) throw ApiException("${seconds}초 후 다시 전송해 주세요.", 429, retryAfterSeconds = seconds)
    }

    // ICE candidates often arrive in bursts. Wait outside the lock and preserve send order.
    suspend fun awaitSlot() {
        while (true) {
            val seconds = tryReserve()
            if (seconds == 0) return
            delay(seconds * 1_000L)
        }
    }

    // Return zero on success or the number of seconds to wait before trying again.
    private suspend fun tryReserve(): Int = mutex.withLock {
        val now = start.elapsedNow().inWholeMilliseconds
        // Use the same margins as the web client at the edges of the server's sliding windows.
        while (sent.isNotEmpty() && now - sent.first() >= 60_050) sent.removeFirst()
        val burstEnds = if (sent.size >= 5) sent[sent.size - 5] + 1_010 else 0L
        val minuteEnds = if (sent.size >= 120) sent.first() + 60_050 else 0L
        val wait = maxOf(burstEnds, minuteEnds, blockedUntil) - now
        if (wait > 0) return@withLock ((wait + 999) / 1_000).toInt()
        sent.addLast(now)
        0
    }

    suspend fun pause(seconds: Int) = mutex.withLock {
        blockedUntil = maxOf(blockedUntil, start.elapsedNow().inWholeMilliseconds + seconds * 1_000L)
    }
}
