package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.SendChatMessageRequest
import io.ktor.websocket.Frame
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class StompSocketTest {
    private val start = CallSignal("room", "id", "CALL", video = true)
    private val accept = start.copy(type = "ACCEPT")
    private val message = SendChatMessageRequest("one", "안녕 👋", "TALK", "room")

    private class SocketFixture {
        val input = Channel<Frame>(Channel.UNLIMITED)
        val sent = Channel<String>(Channel.UNLIMITED)
        val events = Channel<CallEvent>(Channel.UNLIMITED)
        val outgoing = Channel<CallSignal>(Channel.UNLIMITED)
        val window = ChatSendWindow()
        var flushed = false

        fun socket(limits: Boolean) = StompSocket(input, window, limits) { sent.send(it) }

        suspend fun exchange(start: CallSignal, limits: Boolean, invitation: suspend () -> IncomingCall?) {
            socket(limits).exchangeCall(start, events, outgoing, invitation) { flushed = true }
        }

        init { input.trySend(Frame.Text("CONNECTED\nversion:1.2\n\n\u0000")) }

        fun receive(body: String, subscription: String = "calls") {
            input.trySend(Frame.Text("MESSAGE\nsubscription:$subscription\n\n$body\u0000"))
        }
    }

    @Test
    fun socketSubscribesBeforeDialingAndFlushesHangupWhenClosed() = runTest {
        val f = SocketFixture()
        val job = launch {
            f.exchange(start, true) { error("unexpected invite check") }
        }
        assertTrue(f.sent.receive().startsWith("CONNECT\n"))
        assertTrue("destination:/user/queue/audio-call\n" in f.sent.receive())
        assertTrue("destination:/user/queue/request-limit\n" in f.sent.receive())
        assertEquals(start.frame(), f.sent.receive())
        assertEquals(CallEvent.Started, f.events.receive())
        f.receive("""{"callId":"stale","roomId":"room","type":"HANGUP"}""")
        f.receive("""{"callId":"id","roomId":"room","type":"ACCEPT","senderEmail":"peer","video":true}""")
        val received = assertIs<CallEvent.Received>(f.events.receive())
        assertEquals(accept.copy(senderEmail = "peer"), received.signal)
        val offer = start.control("OFFER").copy(targetEmail = "peer", sdp = "local")
        f.outgoing.send(offer)
        assertEquals(offer.frame(), f.sent.receive())
        job.cancelAndJoin()
        assertEquals(start.control("HANGUP").frame(), f.sent.receive())
        assertTrue(f.flushed)
    }

    @Test
    fun recoveryCredentialIsScopedToJoiningAndResumingTheSameCall() {
        val key = newResumeKey()
        assertTrue(Regex("[0-9a-f]{64}").matches(key))
        assertNotEquals(key, newResumeKey())
        for (type in listOf("CALL", "ACCEPT", "RESUME")) assertTrue(key in start.control(type).frame(key))
        for (type in listOf("ICE_CANDIDATE", "OFFER", "ANSWER", "KEEP_ALIVE", "HANGUP")) {
            assertFalse(key in start.control(type).frame(key))
        }
    }

    @Test
    fun disconnectLeavesCallAliveAndNewSocketWaitsForRosterBeforeSending() = runTest {
        val first = SocketFixture()
        val second = SocketFixture()
        val key = newResumeKey()
        val keepAlive = start.control("KEEP_ALIVE")
        val job = launch {
            recoverCall(start, { true }, { first.events.trySend(CallEvent.Recovering) }) { request, resumed ->
                val socket = if (request == start) first else second
                socket.socket(false).exchangeCall(request, first.events, first.outgoing, { fail() }, key, resumed) {
                    socket.flushed = true
                }
            }
        }
        repeat(2) { first.sent.receive() }
        assertEquals(start.frame(key), first.sent.receive())
        assertEquals(CallEvent.Started, first.events.receive())
        first.input.close()
        assertEquals(CallEvent.Recovering, first.events.receive())
        assertFalse(first.flushed)
        assertTrue(first.sent.tryReceive().isFailure)
        first.outgoing.send(keepAlive)
        repeat(2) { second.sent.receive() }
        assertEquals(start.control("RESUME").frame(key), second.sent.receive())
        assertTrue(second.sent.tryReceive().isFailure)
        second.receive("""{"callId":"id","roomId":"room","type":"RESUMED","joined":[{"email":"peer","name":"상대"}]}""")
        assertEquals(listOf(JoinedPeer("peer", "상대")), assertIs<CallEvent.Received>(first.events.receive()).signal.joined)
        assertEquals(keepAlive.frame(), second.sent.receive())
        job.cancelAndJoin()
        assertEquals(start.control("HANGUP").frame(), second.sent.receive())
        assertTrue(second.flushed)
    }

    @Test
    fun deniedResumeNeverSendsQueuedSignalsOrAnotherHangup() = runTest {
        val f = SocketFixture()
        f.outgoing.send(start.control("ICE_CANDIDATE").copy(candidate = "late"))
        f.receive("""{"callId":"id","roomId":"room","type":"RESUME","error":"expired"}""")
        f.socket(false).exchangeCall(start.control("RESUME"), f.events, f.outgoing, { fail() },
            newResumeKey(), { fail("unexpected success") }) { fail("unexpected hangup") }
        repeat(3) { f.sent.receive() }
        assertTrue(f.sent.tryReceive().isFailure)
        assertEquals("expired", assertIs<CallEvent.Received>(f.events.receive()).signal.terminalReason)
    }

    @Test
    fun recoveryHonorsDeadlineAndDoesNotRetryRejectionsOrUnansweredInvites() = runTest {
        val clock = TestTimeSource()
        val attempts = mutableListOf<String>()
        var retries = 0
        assertFailsWith<ApiException> {
            recoverCall(accept, { true }, { retries++ }, clock) { request, _ ->
                attempts.add(request.type)
                clock += 5_000.milliseconds
                throw ApiException("lost")
            }
        }
        assertEquals(listOf("ACCEPT", "RESUME", "RESUME"), attempts)
        assertEquals(1, retries)
        for (connected in listOf(false, true)) {
            assertFailsWith<ApiException> {
                recoverCall(start, { connected }, { fail() }) { _, _ ->
                    throw ApiException("failed", if (connected) 403 else null)
                }
            }
        }
    }

    @Test
    fun staleAcceptDoesNotJoinOrHangUpAnotherSession() = runTest {
        val f = SocketFixture()
        assertFailsWith<ApiException> {
            f.exchange(accept, false) { null }
        }
        assertTrue(f.sent.receive().startsWith("CONNECT\n"))
        assertTrue(f.sent.receive().startsWith("SUBSCRIBE\n"))
        assertTrue(f.sent.tryReceive().isFailure)
        assertTrue(f.events.tryReceive().isFailure)
    }

    @Test
    fun serverTerminationStopsTheWriterWithoutSendingAnotherHangup() = runTest {
        val f = SocketFixture()
        f.receive("""{"callId":"id","roomId":"room","type":"ADMIN_TERMINATED"}""")
        f.exchange(accept, false) { IncomingCall("id", "room", video = true) }
        repeat(2) { f.sent.receive() }
        assertEquals(accept.frame(), f.sent.receive())
        assertTrue(f.sent.tryReceive().isFailure)
        assertEquals(CallEvent.Started, f.events.receive())
        assertEquals("ADMIN_TERMINATED", assertIs<CallEvent.Received>(f.events.receive()).signal.type)
        assertFalse(f.flushed)
    }

    @Test
    fun callRateLimitPausesTheSharedMessageWindow() = runTest {
        val f = SocketFixture()
        f.receive("""{"destination":"/api/audio/signal","message":"잠시 후 시도해 주세요.","retryAfter":"15"}""", "limits")
        val error = assertFailsWith<ApiException> {
            f.exchange(start, true) { null }
        }
        assertEquals(429, error.statusCode)
        assertEquals(15, error.retryAfterSeconds)
        assertEquals(429, assertFailsWith<ApiException> { f.window.reserve() }.statusCode)
    }

    @Test
    fun roomDeliversItsOwnEventsAndRemainsConnectedAfterRateLimit() = runTest {
        val f = SocketFixture()
        val notices = mutableListOf<String>()
        val events = mutableListOf<ChatRoomEvent>()
        val poll = """{"roomId":"room","action":"POLL_UPDATED"}"""
        f.receive(poll, "calls")
        f.receive("""{"destination":"/api/audio/signal","message":"통화","retryAfter":60}""", "limits")
        f.receive("""{"destination":"/api/chat/message/send","message":"잠시 후","retryAfter":9}""", "limits")
        f.receive(poll, "room")
        f.input.close()
        f.socket(true).observeRoom("room", onReady = { send ->
            assertTrue(f.sent.receive().startsWith("CONNECT\n"))
            assertTrue("destination:/sub/chat/room/room\n" in f.sent.receive())
            assertTrue("destination:/user/queue/request-limit\n" in f.sent.receive())
            send(message)
        }, onEvent = { events.add(it) }, onSendLimited = { notices.add(it) })
        assertTrue("destination:/api/chat/message/send\n" in f.sent.receive())
        assertEquals(listOf("잠시 후"), notices)
        assertEquals(listOf<ChatRoomEvent>(ChatRoomEvent.PollUpdated), events)
        assertEquals(9, assertFailsWith<ApiException> { f.window.reserve() }.retryAfterSeconds)
    }

    @Test
    fun legacyRoomSkipsTheOptionalQueueAndLocalRateCheck() = runTest {
        val f = SocketFixture()
        f.input.close()
        f.window.pause(60)
        f.socket(false).observeRoom("room", { send -> send(message) }, {}, { fail(it) })
        assertTrue(f.sent.receive().startsWith("CONNECT\n"))
        assertTrue("id:room\n" in f.sent.receive())
        assertTrue(f.sent.receive().startsWith("SEND\n"))
        assertTrue(f.sent.tryReceive().isFailure)
    }

    @Test
    fun handshakeTimeoutNeverSubscribesOrSendsACall() = runTest {
        val f = SocketFixture()
        f.input.receive() // Simulate a server that never answers CONNECT.
        assertFailsWith<ApiException> { f.exchange(start, true) { fail() } }
        assertTrue(f.sent.receive().startsWith("CONNECT\n"))
        assertTrue(f.sent.tryReceive().isFailure)
        assertTrue(f.events.tryReceive().isFailure)
        assertFalse(f.flushed)
    }

    @Test
    fun cancellingAnOutgoingCallWhileRateLimitedDoesNotDialOrHangUp() = runTest {
        val f = SocketFixture()
        f.window.pause(60)
        val dialing = launch { f.exchange(start, true) { fail() } }
        repeat(3) { f.sent.receive() } // CONNECT and both subscriptions
        dialing.cancelAndJoin()
        assertTrue(f.sent.tryReceive().isFailure)
        assertTrue(f.events.tryReceive().isFailure)
        assertFalse(f.flushed)
    }

    @Test
    fun stompUsesUtf8LengthAndJoinsChunks() = runTest {
        val body = """{"message":"안녕 👋"}"""
        val encoded = stompFrame("SEND", mapOf("destination" to "/api/chat/message/send"), body)
        assertTrue("content-length:${body.encodeToByteArray().size}\n" in encoded)
        assertTrue(encoded.endsWith("\n\n$body\u0000"))

        val websocket = Channel<Frame>(Channel.UNLIMITED)
        websocket.send(Frame.Text("\nCONNEC"))
        websocket.send(Frame.Text("TED\nversion:1.2\n\n\u0000\nMESSAGE\n\n$body\u0000"))
        websocket.close()
        val reader = StompReader(websocket)
        assertEquals(StompFrame("CONNECTED", ""), reader.nextFrame())
        assertEquals(StompFrame("MESSAGE", body), reader.nextFrame())
        assertNull(reader.nextFrame())
    }

    @Test
    fun roomFramesIgnorePrivateLimitNotices() = runTest {
        val body = """{"destination":"/api/chat/message/send","message":"잠시 후 다시 전송해 주세요.","retryAfter":"12"}"""
        val socket = Channel<Frame>(Channel.UNLIMITED)
        socket.send(Frame.Text("MESSAGE\r\nsubscription:limits\r\n\r\n$body\u0000"))
        socket.send(Frame.Text("MESSAGE\nsubscription:room\n\n$body\u0000"))
        socket.close()
        val reader = StompReader(socket)
        assertEquals(12, reader.nextFrame()?.chatLimitNotice("/api/chat/message/send")?.retryAfter)
        assertNull(reader.nextFrame()?.chatLimitNotice("/api/chat/message/send"))
    }

    @Test
    fun roomDecodesPostsEditsAndPolls() {
        val body = """{"id":"m1","roomId":"r","type":"IMAGE","message":"사진을 보냈습니다","replyToId":null,"email":"me@example.invalid","registerTime":"2026-12-12T08:10:00","list":["/p.jpg"]}"""
        val frame = StompFrame("MESSAGE", body, "room")
        val posted = assertIs<ChatRoomEvent.Posted>(frame.roomEvent("r")).message
        assertEquals(listOf("/p.jpg"), posted.list)
        assertEquals("me@example.invalid", posted.senderEmail)
        assertNull(frame.roomEvent("another-room"))
        assertNull(frame.copy(subscription = "limits").roomEvent("r"))

        val text = """{"id":"m2","roomId":"r","message":"답장","registerTime":"2026-12-12T08:10:01","member":{"email":"reader@example.invalid"},"list":null,"replyToId":"m1"}"""
        val reply = assertIs<ChatRoomEvent.Posted>(frame.copy(body = text).roomEvent("r")).message
        assertEquals("m1", reply.replyToId)
        assertEquals("reader@example.invalid", reply.senderEmail)
        assertTrue(reply.list.isEmpty())
        for (action in listOf("UPDATED", "DELETED_FOR_ALL")) {
            val change = frame.copy(body = """{"id":"m2","action":"$action","message":"변경됨","editedByAdmin":true}""")
            assertEquals(ChatMessageChange("m2", action, "변경됨", true), assertIs<ChatRoomEvent.Changed>(change.roomEvent("r")).change)
        }
        assertEquals(ChatRoomEvent.PollUpdated, frame.copy(body = """{"action":"POLL_UPDATED"}""").roomEvent("r"))
        assertNull(frame.copy(body = """{"action":"unknown","id":"m1"}""").roomEvent("r"))
        assertNull(frame.copy(body = "invalid").roomEvent("r"))
    }

    @Test
    fun chatHonorsBurstMinuteAndServerLimits() = runTest {
        val clock = TestTimeSource()
        val window = ChatSendWindow(clock)
        repeat(24) { batch ->
            repeat(5) { window.reserve() }
            if (batch == 0) assertEquals(2, assertFailsWith<ApiException> { window.reserve() }.retryAfterSeconds)
            clock += 1_010.milliseconds
        }
        assertEquals(36, assertFailsWith<ApiException> { window.reserve() }.retryAfterSeconds)
        clock += 36_000.milliseconds
        window.reserve()
        window.pause(9)
        window.pause(1)
        clock += 8_500.milliseconds
        assertEquals(1, assertFailsWith<ApiException> { window.reserve() }.retryAfterSeconds)
        clock += 500.milliseconds
        window.reserve()
    }
}
