package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.feature.roof.RoofRoom
import com.kwanwoo.app.feature.roof.RoofVoice
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CallSessionTest {
    private val start = CallSignal("room", "id", "CALL", video = true)
    private val accept = start.copy(type = "ACCEPT")

    @Test
    fun invitationsUseTheExactRoomCallAndMediaType() = runTest {
        MockEngine { request ->
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api/chat/audio/ice-servers" -> respond(
                    """{"iceServers":[{"urls":["stun:example.invalid"]},{"urls":["turn:one.invalid","turns:two.invalid"],"username":"temporary","credential":"fixture"}]}""",
                    headers = jsonHeaders,
                )
                "/api/chat/audio/incoming" -> {
                    assertEquals("room", request.url.parameters["roomId"])
                    respond("""{"callId":"id","roomId":"room","video":true,"type":"CALL"}""", headers = jsonHeaders)
                }
                else -> error("unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            val servers = api.callIceServers()
            assertEquals(2, servers.size)
            assertNull(servers.first().username)
            assertEquals(2, servers.last().urls.size)
            assertEquals("fixture", servers.last().credential)
            val call = assertNotNull(api.loadIncomingCall("room"))
            assertTrue(accept.matchesInvite(call))
            assertFalse(accept.matchesInvite(null))
            assertFalse(accept.matchesInvite(call.copy(callId = "later")))
            assertFalse(accept.matchesInvite(call.copy(roomId = "other")))
            assertFalse(accept.matchesInvite(call.copy(video = false)))
        }
    }

    @Test
    fun eachOutgoingCallHasItsOwnIdAndControlsCarryNoMediaData() {
        val room = VoiceCall("room")
        val first = room.startSignal(false)
        assertEquals("CALL", first.type)
        assertEquals(false, first.video)
        assertNotEquals(first.callId, room.startSignal(false).callId)
        assertTrue(first.frame().contains("\"video\":false"))
        assertEquals(accept, VoiceCall("room", "id", true).startSignal(true))
        val offer = start.control("OFFER").copy(sdp = "v=0\r\ns=테스트\r\n", targetEmail = "peer")
        val encoded = offer.frame()
        val body = encoded.substringAfter("\n\n").dropLast(1)
        assertTrue("destination:/api/audio/signal\n" in encoded)
        assertTrue("content-length:${body.encodeToByteArray().size}\n" in encoded)
        val frame = StompFrame("MESSAGE", body, "calls")
        assertEquals(offer, frame.callSignal())
        assertNull(frame.copy(subscription = "room").callSignal())
        assertNull(frame.copy(body = "invalid").callSignal())
        assertEquals(CallSignal("room", "id", "HANGUP"), offer.control("HANGUP"))
    }

    private suspend fun CallSession.signal(
        type: String, peer: String? = null, sdp: String? = null, candidate: String? = null,
    ) = handle(CallEvent.Received(start.control(type).copy(senderEmail = peer, sdp = sdp, candidate = candidate)))

    @Test
    fun pushOpensOnlyTheExactLiveCallAfterServerValidation() = runTest {
        MockEngine { request ->
            assertEquals("/api/chat/audio/incoming", request.url.encodedPath)
            assertEquals("room", request.url.parameters["roomId"])
            respond("""{"callId":"id","roomId":"room","video":true}""", headers = jsonHeaders)
        }.use { engine ->
            val state = AppNotifications(engine.testApi())
            val path = "/chat/chatRoom?roomId=room&callId=id"
            val alert = RemoteNotification(1, "", notiGroup = "CALL", url = path)
            assertFalse(state.openCall(alert.copy(notiGroup = "CHAT")))
            assertFalse(state.openCall(alert.copy(url = "https://other.invalid$path")))
            assertFalse(state.openCall(alert.copy(url = "$path&callId=other")))
            assertFalse(state.openCall(alert.copy(url = path + "-expired")))
            assertNull(state.incomingCall)
            assertTrue(state.openCall(alert))
            assertTrue(state.openedFromPush)
            assertEquals(IncomingCall("id", "room", video = true), state.incomingCall)
            state.dismissCall("id")
            assertFalse(state.openCall(alert))
        }
    }

    @Test
    fun slowBackgroundPollCannotDismissNewlyValidatedPush() = runTest {
        val polling = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        MockEngine { request ->
            if (request.url.encodedPath == "/api/chat/client/devices") {
                val device = ChatDevice("device", "Test", "ANDROID", "test", "1.0",
                    messages = true, calls = true, online = true, current = true)
                return@MockEngine respond(Json.encodeToString(listOf(device)), headers = jsonHeaders)
            }
            assertEquals("/api/chat/audio/incoming", request.url.encodedPath)
            if (request.url.parameters["roomId"] == null) {
                polling.complete(Unit)
                finish.await()
                respond("", io.ktor.http.HttpStatusCode.NoContent)
            } else respond("""{"callId":"id","roomId":"room"}""", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            api.chatClient.register()
            val state = AppNotifications(api)
            val old = launch {
                state.pollIncomingCalls(false) { fail() }
                assertTrue(polling.isCompleted, "Expected a background incoming-call request")
            }
            polling.await()
            val notification = RemoteNotification(1, "", notiGroup = "CALL", url = "/chat/chatRoom?roomId=room&callId=id")
            assertTrue(state.openCall(notification))
            finish.complete(Unit)
            old.join()
            assertEquals("id", state.incomingCall?.callId)
            assertTrue(state.openedFromPush)
        }
    }

    @Test
    fun resumedRosterKeepsElapsedTimeAndRestartsOnlyDisconnectedOfferer() = runTest {
        val media = TestMedia()
        val session = CallSession(start, media)
        session.handle(CallEvent.Started)
        for (id in listOf("peer", "gone")) {
            session.signal("ACCEPT", id)
            session.outgoing.receive()
            session.signal("ANSWER", id, "remote")
            session.handle(CallEvent.Connection(id, true))
        }
        session.handle(CallEvent.Recovering)
        session.handle(CallEvent.Connection("peer", false))
        repeat(6) { session.handle(CallEvent.Tick) }
        assertTrue(session.outgoing.tryReceive().isFailure)
        session.handle(CallEvent.Received(start.control("RESUMED").copy(joined = listOf(JoinedPeer("peer")))))
        assertEquals(PeerState.LEFT, session.peers["gone"]?.state)
        assertEquals("peer", session.outgoing.receive().targetEmail)
        assertEquals("offer peer true", media.operations.last())
        session.handle(CallEvent.Connection("peer", true))
        repeat(24) { session.handle(CallEvent.Tick) }
        assertEquals(start.control("KEEP_ALIVE"), session.outgoing.receive())
        session.handle(CallEvent.Recovering)
        repeat(10) { session.handle(CallEvent.Tick) }
        assertNotNull(session.ended)
    }

    @Test
    fun callerOffersOnceAndBuffersRemoteIceUntilAnswer() = runTest {
        val media = TestMedia()
        val session = CallSession(start, media)
        session.handle(CallEvent.Started)
        session.signal("ACCEPT", "peer")
        session.signal("ACCEPT", "peer")
        val offer = session.outgoing.receive()
        assertEquals("OFFER", offer.type)
        assertEquals("peer", offer.targetEmail)
        assertTrue(session.outgoing.tryReceive().isFailure)
        session.signal("ICE_CANDIDATE", "peer", candidate = "early")
        assertEquals(listOf("offer peer false"), media.operations)
        session.signal("ANSWER", "peer", "remote")
        session.signal("ICE_CANDIDATE", "peer", candidate = "later")
        assertEquals(listOf("offer peer false", "set peer remote", "ice peer early", "ice peer later"), media.operations)
        session.handle(CallEvent.LocalIce("peer", Candidate("local", "audio", 1)))
        assertEquals(start.control("ICE_CANDIDATE").copy(targetEmail = "peer", candidate = "local", sdpMid = "audio",
            sdpMLineIndex = 1), session.outgoing.receive())
        session.handle(CallEvent.Connection("peer", true))
        repeat(30) { session.handle(CallEvent.Tick) }
        assertEquals(start.control("KEEP_ALIVE"), session.outgoing.receive())
        assertNull(session.ended)
    }

    @Test
    fun groupJoinAnswersExistingPeersAndOffersOnlyToNewArrivals() = runTest {
        val media = TestMedia()
        val session = CallSession(accept, media)
        session.signal("ACCEPTED")
        session.signal("ICE_CANDIDATE", "a", candidate = "early")
        session.signal("OFFER", "a", "remote")
        assertEquals(listOf("answer a remote", "ice a early"), media.operations)
        assertEquals("ANSWER", session.outgoing.receive().type)
        session.handle(CallEvent.Connection("a", true))
        session.signal("ACCEPT", "b")
        assertEquals("b", session.outgoing.receive().targetEmail)
        session.signal("ANSWER", "b", "remote")
        session.handle(CallEvent.Connection("b", true))
        session.signal("PARTICIPANT_REJECTED", "c")
        session.signal("PARTICIPANT_LEFT", "a")
        session.handle(CallEvent.Connection("a", true))
        session.handle(CallEvent.LocalIce("a", Candidate("stale", null, 0)))
        assertTrue(session.outgoing.tryReceive().isFailure)
        assertEquals(PeerState.LEFT, session.peers["a"]?.state)
        assertEquals(PeerState.CONNECTED, session.peers["b"]?.state)
        assertEquals(PeerState.REJECTED, session.peers["c"]?.state)
        assertNull(session.ended)
        session.signal("HANGUP", "b")
        assertNotNull(session.ended)
    }

    @Test
    fun onlyOffererRestartsIceAndFailureIsIsolatedToOnePeer() = runTest {
        val media = TestMedia()
        val session = CallSession(accept, media)
        session.handle(CallEvent.Started)
        session.signal("OFFER", "a", "offer")
        session.signal("ACCEPT", "b")
        session.signal("ANSWER", "b", "answer")
        repeat(2) { session.outgoing.receive() }
        for (id in listOf("a", "b")) {
            session.handle(CallEvent.Connection(id, true))
            repeat(2) { session.handle(CallEvent.Connection(id, false)) }
        }
        assertEquals("b", session.outgoing.receive().targetEmail)
        assertTrue(session.outgoing.tryReceive().isFailure)
        assertEquals("offer b true", media.operations.last())
        session.signal("ANSWER", "b", "answer2")
        session.handle(CallEvent.Connection("b", true))
        repeat(12) { session.handle(CallEvent.Tick) }
        assertEquals(PeerState.FAILED, session.peers["a"]?.state)
        assertEquals(PeerState.CONNECTED, session.peers["b"]?.state)
        assertNull(session.ended)
    }

    @Test
    fun timeoutAndRemoteTerminationAreFinalAndScopedToTheCall() = runTest {
        val session = CallSession(start, TestMedia())
        session.handle(CallEvent.Started)
        session.handle(CallEvent.Received(start.control("HANGUP").copy(roomId = "other")))
        session.handle(CallEvent.Received(start.control("HANGUP").copy(callId = "old")))
        repeat(29) { session.handle(CallEvent.Tick) }
        assertNull(session.ended)
        session.handle(CallEvent.Tick)
        assertNotNull(session.ended)
        session.signal("ACCEPT", "late")
        assertTrue(session.outgoing.tryReceive().isFailure)
        for (type in listOf("REJECT", "HANGUP", "ADMIN_TERMINATED", "DISCONNECTED")) {
            val active = CallSession(start, TestMedia())
            active.signal(type)
            assertNotNull(active.ended)
        }
    }

    @Test
    fun earlyIceIsBoundedAndOnlyReleasedForTheMatchingParticipant() = runTest {
        val media = TestMedia()
        val call = CallSession(accept, media)
        repeat(130) { call.signal("ICE_CANDIDATE", "a", candidate = "candidate-$it") }
        call.signal("ICE_CANDIDATE", "b", candidate = "other")
        assertTrue(call.peers.isEmpty())
        call.signal("OFFER", "b", "remote")
        assertEquals(listOf("answer b remote", "ice b other"), media.operations)
        call.signal("OFFER", "a", "remote")
        assertEquals((0 until 128).map { "ice a candidate-$it" }, media.operations.drop(3))
        call.signal("PARTICIPANT_LEFT", "a")
        call.signal("ICE_CANDIDATE", "a", candidate = "stale")
        assertEquals("remove a", media.operations.last())
        assertNull(call.ended)
    }

    private fun callEngine(
        onReject: () -> Unit = { fail("unexpected rejection") },
        onSignaling: () -> Unit = { fail("unexpected signaling") },
    ) = MockEngine { request ->
        when (request.url.encodedPath) {
            "/api/chat/rooms/room/details" -> respond(
                """{"roomId":"room","name":"통화","participants":[{"name":"A","email":"a"},{"name":"B","email":"b"}]}""",
                headers = jsonHeaders,
            )
            "/api/chat/audio/ice-servers" -> respond("""{"iceServers":[{"urls":["stun:example.invalid"]}]}""", headers = jsonHeaders)
            "/api/chat/audio/id/reject" -> {
                assertEquals(HttpMethod.Post, request.method)
                onReject()
                respond("{}", headers = jsonHeaders)
            }
            "/js/chat/chat.js" -> {
                onSignaling()
                awaitCancellation()
            }
            else -> error("unexpected request")
        }
    }

    @Test
    fun backgroundLockPreservesCameraPreferenceAndCancellationReleasesMediaOnce() = runTest {
        val signaling = CompletableDeferred<Unit>()
        val media = TestMedia()
        val call = CallSession(start, media)
        call.privacyChanged(true)
        callEngine(onSignaling = { signaling.complete(Unit) }).use { engine ->
            val job = backgroundScope.launch { call.run(engine.testApi()) { fail("unexpected logout") } }
            signaling.await()
            assertTrue(call.ready)
            assertEquals(listOf("camera false"), media.operations)
            call.toggleCamera()
            assertTrue(call.cameraOn)
            call.privacyChanged(false)
            call.toggleCamera()
            call.privacyChanged(true)
            call.privacyChanged(false)
            assertFalse(call.cameraOn)
            job.cancelAndJoin()
            assertFalse(call.ready)
            assertEquals(listOf("camera false", "camera true", "camera false", "close"), media.operations)
        }
    }

    @Test
    fun sharingBlocksCameraChangesAndLockStopsSharingWithoutUnmutingCamera() = runTest {
        val signaling = CompletableDeferred<Unit>()
        val media = TestMedia()
        val call = CallSession(start, media)
        callEngine(onSignaling = { signaling.complete(Unit) }).use { engine ->
            val job = backgroundScope.launch { call.run(engine.testApi()) { fail() } }
            signaling.await()
            call.selectDevice("disconnected")
            assertNotNull(call.warning)
            call.selectDevice("available")
            assertNull(call.warning)
            call.toggleCamera()
            media.sharing = true
            call.handle(CallEvent.Sharing(true))
            call.toggleCamera()
            assertTrue(call.sharing)
            assertFalse(call.cameraOn)
            call.privacyChanged(true)
            assertEquals(listOf("camera false", "stop sharing"), media.operations)
            call.handle(CallEvent.Sharing(false))
            call.privacyChanged(false)
            assertFalse(call.sharing)
            assertFalse(call.cameraOn)
            job.cancelAndJoin()
        }
    }

    @Test
    fun unavailableDevicesKeepIncomingVideoReceiveOnly() = runTest {
        val signaling = CompletableDeferred<Unit>()
        val media = TestMedia(unavailable = true)
        val call = CallSession(accept, media)
        callEngine(onSignaling = { signaling.complete(Unit) }).use { engine ->
            val job = backgroundScope.launch { call.run(engine.testApi()) { fail() } }
            signaling.await()
            assertTrue(call.ready && call.video && call.listenOnly)
            call.toggleMic()
            call.toggleCamera()
            call.handle(CallEvent.SystemMute(false))
            call.privacyChanged(true)
            call.privacyChanged(false)
            assertFalse(call.micOn)
            assertFalse(call.cameraOn)
            assertTrue(media.operations.isEmpty())
            call.signal("OFFER", "peer", "remote")
            assertEquals("ANSWER", call.outgoing.receive().type)
            job.cancelAndJoin()
        }
    }

    @Test
    fun engineFailureDeclinesIncomingCallAndReleasesMedia() = runTest {
        val media = TestMedia(failEngine = true)
        var rejected = false
        callEngine(onReject = { rejected = true }).use { engine ->
            val session = CallSession(accept, media)
            // MockEngine runs requests on another dispatcher. Keep the 2s decline timeout on real time.
            withContext(Dispatchers.Default) { session.run(engine.testApi()) { fail("unexpected logout") } }
            assertEquals("오디오 출력 오류", session.ended)
            assertTrue(rejected)
            assertEquals(listOf("close"), media.operations)
        }
    }

    @Test
    fun openingRoomChatAndReturningPreservesTheActiveCall() = runTest {
        for (video in listOf(false, true)) {
            val signaling = CompletableDeferred<Unit>()
            val media = TestMedia()
            callEngine(onSignaling = { signaling.complete(Unit) }).use { engine ->
                val calls = CallController(engine.testApi()) { backgroundScope }
                val request = VoiceCall("room", video = video, listenOnly = video)
                calls.open(request)
                calls.start(request, media)
                signaling.await()
                val active = assertNotNull(calls.session)
                calls.showChat(active)
                assertSame(active, calls.chatSession)
                calls.showCall()
                assertNull(calls.chatSession)
                assertSame(active, calls.session)
                assertSame(request, calls.request)
                assertTrue(active.ready)
                assertTrue(media.operations.isEmpty())
                calls.showChat(active)
                calls.end()
                media.released.await()
                assertNull(calls.chatSession)
                assertEquals(listOf("close"), media.operations)
            }
        }
    }

    @Test
    fun changingViewsDoesNotStartAnotherCallAndAccountExitClosesMedia() = runTest {
        val media = TestMedia(waitForPermission = true)
        val other = TestMedia()
        callEngine().use { engine ->
            val calls = CallController(engine.testApi()) { backgroundScope }
            calls.open(VoiceCall("room"))
            calls.choose(true)
            val request = assertNotNull(calls.request)
            calls.start(request, media)
            media.preparing.await()
            val session = assertNotNull(calls.session)
            calls.pictureInPicture = true
            calls.open(VoiceCall("another"))
            calls.pictureInPicture = false
            calls.start(request, other)
            assertSame(session, calls.session)
            assertSame(request, calls.request)
            assertFalse(other.preparing.isCompleted)
            assertTrue(media.operations.isEmpty())
            calls.end()
            calls.end()
            media.released.await()
            assertNull(calls.session)
            assertNull(calls.request)
            assertEquals(listOf("close"), media.operations)

            // A late permission response belongs to the previous attempt in the same room.
            calls.open(request.copy())
            calls.start(request, other)
            assertNull(calls.session)
            assertFalse(other.preparing.isCompleted)
            calls.end()
        }
    }

    @Test
    fun systemActionsKeepControlStateAndTheConnectionInSync() = runTest {
        val media = TestMedia()
        val call = CallSession(start, media)
        call.handle(CallEvent.Started)
        call.signal("ACCEPT", "peer")
        call.handle(CallEvent.Connection("peer", true))
        call.handle(CallEvent.SystemMute(true))
        call.handle(CallEvent.Output(true))
        assertFalse(call.micOn)
        assertTrue(call.loudspeaker)
        call.handle(CallEvent.Connection("peer", true))
        call.handle(CallEvent.SystemMute(false))
        call.handle(CallEvent.Output(false))
        assertTrue(call.micOn)
        assertFalse(call.loudspeaker)
        assertEquals(1, media.connectedCount)
        assertNull(call.ended)
    }

    @Test fun rooftopWaitsForRosterAndPublishesOnlyOneGatheredDescriptionPerPeer() = runTest {
        val sdp = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=candidate:1 1 udp 1 192.0.2.1 1000 typ host\r\n"
        val media = TestMedia(gathered = sdp)
        val room = RoofRoom(false).apply { self = "m" }
        val packets = Channel<JsonObject>(16)
        val voice = RoofVoice(room, 2) { packets.trySend(it).isSuccess }
        room.voice = voice
        val engine = MockEngine { req ->
            assertEquals("/api/chat/audio/ice-servers", req.url.encodedPath)
            respond("""{"iceServers":[{"urls":["stun:example.invalid"]}]}""", headers = jsonHeaders)
        }
        val job = launch { voice.start(media, engine.testApi()) { fail("unexpected session expiry") } }
        fun peer(id: String) = buildJsonObject { put("voiceId", id) }
        fun signal(id: String, kind: String, recipient: String = "m.2") = buildJsonObject {
            put("from", id); put("to", recipient); put("kind", kind); put("sdp", sdp)
        }
        try {
            assertEquals("voiceJoin", packets.receive().str("type"))
            voice.signal("voiceSignal", signal("a.1", "offer"))
            assertTrue(media.operations.isEmpty())
            val roster = listOf(peer("a.1"), peer("m.2"), peer("z.1"))
            voice.roster(roster)
            voice.roster(roster)
            assertTrue(voice.joined)
            val sent = List(2) { packets.receive() }
            assertEquals(mapOf("a.1" to "answer", "z.1" to "offer"), sent.associate { it.str("to") to it.str("kind") })
            assertTrue(sent.all { it.str("type") == "voiceSignal" && it.str("sdp") == sdp && it.str("round") == "2" })
            voice.signal("voiceSignal", signal("z.1", "answer", "m.1"))
            voice.signal("voiceSignal", signal("z.1", "answer"))
            voice.signal("voiceSignal", signal("z.1", "answer"))
            voice.signal("voiceSignal", signal("a.1", "offer"))
            kotlinx.coroutines.yield()
            assertEquals(1, media.operations.count { it.startsWith("set z.1") })
            assertEquals(1, media.operations.count { it.startsWith("answer a.1") })
            voice.roster(listOf(peer("m.2"), peer("z.1")))
            assertTrue("remove a.1" in media.operations)
            voice.leave()
            assertEquals("voiceLeave", packets.receive().str("type"))
            assertNull(room.voice)
            assertEquals(1, media.operations.count { it == "close" })
        } finally {
            job.cancelAndJoin()
            engine.close()
        }
    }

    private class TestMedia(
        private val failEngine: Boolean = false, private val waitForPermission: Boolean = false,
        private val unavailable: Boolean = false,
        private val gathered: String? = null,
    ) : CallMedia {
        val preparing = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        var connectedCount = 0
        override fun connected() { connectedCount++ }
        val operations = mutableListOf<String>()
        override var listenOnly = false
        override suspend fun prepare(video: Boolean, incoming: Boolean, servers: List<RtcIceServer>, listenOnly: Boolean, event: (CallEvent) -> Unit) {
            this.listenOnly = listenOnly || unavailable
            preparing.complete(Unit)
            if (waitForPermission) awaitCancellation()
            if (failEngine) throw ApiException("오디오 출력 오류")
        }
        override suspend fun offer(peer: String, restart: Boolean): String {
            operations += "offer $peer $restart"
            return "offer"
        }
        override suspend fun answer(peer: String, offer: String): String {
            operations += "answer $peer $offer"
            return "answer"
        }
        override suspend fun receiveAnswer(peer: String, answer: String) { operations += "set $peer $answer" }
        override fun localSdp(peer: String, completeOnly: Boolean) = gathered
        override fun addCandidate(peer: String, ice: Candidate) { operations += "ice $peer ${ice.value}" }
        override fun remove(peer: String) { operations += "remove $peer" }
        override fun microphone(enabled: Boolean) = Unit
        override fun camera(enabled: Boolean) { operations += "camera $enabled" }
        override fun switchCamera() = Unit
        override fun useSpeakerForVideo() = true
        override fun speaker(enabled: Boolean) = true
        override fun audioDevices() = emptyList<CallAudioDevice>()
        override fun selectDevice(id: String) = id == "available"
        @Composable override fun ShareControl() = Unit
        override fun stopSharing() { if (sharing) operations += "stop sharing" }
        var sharing = false
        override fun close() {
            operations += "close"
            released.complete(Unit)
        }
        @Composable override fun Video(peer: String?, modifier: Modifier) = Unit
    }
}
