package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.studyAccessCookie
import com.kwanwoo.app.core.network.studyHost
import com.kwanwoo.app.data.BoardPreview
import com.kwanwoo.app.data.MemoryTokens
import com.kwanwoo.app.data.PushToken
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.SendChatMessageRequest
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.registerPush
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.data.unregisterPush
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.websocket.Frame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ChatApiTest {
    @Test
    fun pagedChatSearchUsesTheHeaderAndPreservesLegacyArrayCompatibility() = runTest {
        MockEngine { request ->
            assertEquals("/api/chat/messages/search", request.url.encodedPath)
            assertEquals("검색", request.url.parameters["query"])
            assertEquals("2026-01-01", request.url.parameters["from"])
            val first = request.url.parameters["page"] == "0"
            val headers = if (first) headersOf(
                HttpHeaders.ContentType to listOf("application/json"), "X-Has-Next" to listOf("true"),
            ) else jsonHeaders
            respond("""[{"id":"a","text":"검색","sentAt":"2026-01-02"}]""", headers = headers)
        }.use { engine ->
            val api = engine.testApi()
            assertTrue(api.searchChat("room", " 검색 ", "2026-01-01", "").hasNext)
            assertFalse(api.searchChat("room", "검색", "2026-01-01", "", 1).hasNext)
        }
    }

    @Test
    fun pagedAdminRoomsUseTheServerOffsetAndFilter() = runTest {
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") {
                return@MockEngine respond("""{"features":["adminRoomPages"]}""", headers = jsonHeaders)
            }
            assertEquals("/api/admin/chat/rooms", request.url.encodedPath)
            assertEquals("공부", request.url.parameters["query"])
            assertEquals("1", request.url.parameters["page"])
            respond("""{"rooms":[{"roomId":"r","name":"공부방","participantCount":3}],"offset":30,"hasNext":true}""",
                headers = jsonHeaders)
        }.use { engine ->
            val page = engine.testApi().adminRoomPage(" 공부 ", 1)
            assertEquals(AdminChatRoom(31, "r", "공부방", 3), page.rows.single())
            assertTrue(page.hasNext)
        }
    }

    @Test
    fun legacyServerDoesNotReceivePushOrReceiptRequests() = runTest {
        MockEngine { request ->
            assertEquals("/api/mobile/auth/me", request.url.encodedPath)
            respond("{}", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            api.registerPush("install", PushToken("ANDROID", "token"))
            api.unregisterPush("install")
            val draft = SendChatMessageRequest("m1", "안녕", "TALK", "room-1")
            assertFailsWith<ApiException> { api.confirmChatMessage(draft) { awaitCancellation() } }
        }
    }

    @Test
    fun adminListsAllRoomsInOrderWithoutJoining() = runTest {
        val rows = """
            <tr><td><span>1</span></td><td><a href="chatRoom?roomId=new-room">스터디 &amp; 독서</a></td><td><span>12</span></td></tr>
            <tr><td><span>2</span></td><td><a href="/chat/chatRoom?roomId=old-room">이전 방</a></td><td><span>0</span></td></tr>
        """.trimIndent()
        fun page(rows: String) = """
            <table><tbody><tr><td>다른 표</td></tr></tbody></table>
            <div class="admin-chat-table-scroll" aria-labelledby="admin-chat-list-title">
              <table><thead><tr><th>방 번호</th><th>방 이름</th><th>참여 인원</th></tr></thead><tbody>$rows</tbody></table>
            </div>
        """.trimIndent()
        var html = page(rows)
        MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("{}", headers = jsonHeaders)
            assertEquals("/chat/chatList", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond(html, headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(listOf(AdminChatRoom(1, "new-room", "스터디 & 독서", 12), AdminChatRoom(2, "old-room", "이전 방", 0)),
                api.loadAdminChatRooms())
            html = page("")
            assertTrue(api.loadAdminChatRooms().isEmpty())
            html = page(rows.replace("chatRoom?roomId=new-room", "https://example.invalid/chat/chatRoom?roomId=new-room"))
            assertFailsWith<ApiException> { api.loadAdminChatRooms() }
            html = "<h1>채팅</h1><table><tbody>$rows</tbody></table>"
            assertFailsWith<ApiException> { api.loadAdminChatRooms() }
        }
    }

    @Test
    fun supportedAdminRoomsUseJsonAndPreserveOrder() = runTest {
        val paths = mutableListOf<String>()
        MockEngine { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["adminChatRooms"]}""", headers = jsonHeaders)
                "/api/admin/chat/rooms" -> respond("""{"rooms":[{"roomId":"b","name":"새 방","participantCount":8},{"roomId":"a","name":"이전 방","participantCount":2}]}""", headers = jsonHeaders)
                else -> error("unexpected request")
            }
        }.use { engine ->
            val rooms = engine.testApi().loadAdminChatRooms()
            assertEquals(listOf(AdminChatRoom(1, "b", "새 방", 8), AdminChatRoom(2, "a", "이전 방", 2)), rooms)
        }
        assertEquals(listOf("/api/mobile/auth/me", "/api/admin/chat/rooms"), paths)
    }

    @Test
    fun adminListRequiresAuthAfterRefresh() = runTest {
        val paths = mutableListOf<String>()
        MockEngine { request ->
            val path = request.url.encodedPath
            paths.add(path)
            when (path) {
                "/chat/chatList" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/member/login"))
                "/api/mobile/auth/me" -> respond("""{"id":1,"role":"ADMIN"}""", headers = jsonHeaders)
                else -> error("Unexpected path $path")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(401, assertFailsWith<ApiException> { api.loadAdminChatRooms() }.statusCode)
        }
        assertEquals(listOf("/api/mobile/auth/me", "/chat/chatList", "/api/mobile/auth/me", "/chat/chatList"), paths)
    }

    @Test
    fun adminJoinsOnlySelectedUnjoinedRoom() = runTest {
        val calls = mutableListOf<Pair<HttpMethod, String>>()
        MockEngine { request ->
            val path = request.url.encodedPath
            calls.add(request.method to path)
            when (path) {
                "/api/chat/rooms" -> respond("""{"result":1,"list":[{"roomId":"joined","name":"참여한 방"}]}""", headers = jsonHeaders)
                "/api/chat/rooms/selected/membership" -> respond("", HttpStatusCode.NoContent)
                "/api/chat/rooms/selected/details" -> respond("""
                    {"roomId":"selected","name":"선택한 방","participants":[
                      {"email":"admin@example.test","name":"나","me":true},
                      {"email":"member@example.test","name":"참여자","me":false}]}
                """.trimIndent(), headers = jsonHeaders)
                "/api/chat/rooms/removed/membership" -> respond("", HttpStatusCode.NotFound)
                else -> error("Unexpected path $path")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertEquals("참여한 방", api.openAdminRoom("joined").name)
            val selected = api.openAdminRoom("selected")
            assertEquals("선택한 방", selected.name)
            assertEquals(listOf("member@example.test"), selected.participants.map { it.email })
            assertEquals(404, assertFailsWith<ApiException> { api.openAdminRoom("removed") }.statusCode)
        }
        assertEquals(listOf(
            HttpMethod.Get to "/api/chat/rooms",
            HttpMethod.Get to "/api/chat/rooms",
            HttpMethod.Put to "/api/chat/rooms/selected/membership",
            HttpMethod.Get to "/api/chat/rooms/selected/details",
            HttpMethod.Get to "/api/chat/rooms",
            HttpMethod.Put to "/api/chat/rooms/removed/membership",
        ), calls)
    }

    @Test
    fun roomInputsRespectTheAction() {
        assertNull(RoomAction.CREATE.parse("   "))
        assertEquals("스터디 모임", RoomAction.CREATE.parse("  스터디 모임  "))
        assertNull(RoomAction.JOIN.parse("스터디 모임"))
        assertNull(RoomAction.JOIN.parse("https://example.invalid/chat/chatRoom?roomId=room-1"))
        assertEquals("room-1", RoomAction.JOIN.parse(chatRoomWebUrl("room-1")))
    }

    @Test
    fun groupCreationUsesThePublicId() = runTest {
        val id = "4acd2014-cd5c-4212-b691-c1cb083ae558"
        MockEngine { request ->
            assertEquals("/api/chat/createRoom", request.url.encodedPath)
            assertEquals(HttpMethod.Post, request.method)
            respond("""{"result":17,"roomId":"$id"}""", headers = jsonHeaders)
        }.use { engine ->
            val chats = ChatListState(engine.testApi(), AppNavigation()) { error("Unexpected sign-out") }
            val room = chats.createOrJoin(RoomAction.CREATE, "모임")
            assertEquals(id, room?.roomId)
            assertEquals("모임", room?.name)
            assertEquals(1, chats.revision)
            assertEquals(1, engine.requestHistory.size)
        }
    }

    @Test
    fun legacyCreationExcludesKnownRooms() = runTest {
        var creates = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["adminRoomPages"]}""", headers = jsonHeaders)
                "/api/admin/chat/rooms" -> respond(
                    """{"rooms":[{"roomId":"older","name":"모임","participantCount":1}]}""",
                    headers = jsonHeaders,
                )
                "/api/chat/createRoom" -> {
                    creates++
                    respond("""{"result":7}""", headers = jsonHeaders)
                }
                "/api/chat/rooms" -> respond("""{"result":1,"list":[
                    {"roomId":"older","name":"모임"},{"roomId":"new","name":"모임"}
                ]}""", headers = jsonHeaders)
                else -> error("Unexpected URL " + request.url)
            }
        }.use { engine ->
            val chats = ChatListState(engine.testApi(), AppNavigation()) { error("Unexpected sign-out") }
            chats.load(RemoteMember(role = "ADMIN")) { error("Member already loaded") }
            assertEquals("new", chats.createOrJoin(RoomAction.CREATE, "모임")?.roomId)
            chats.clearAdminRooms()
            assertNull(chats.createOrJoin(RoomAction.CREATE, "모임"))
            assertEquals(2, chats.revision)
            assertEquals(2, creates)
        }
    }

    @Test
    fun joiningRefreshesOnlyAfterSuccess() = runTest {
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/chat/rooms/missing/membership" -> respond("", HttpStatusCode.NotFound)
                "/api/chat/rooms/room-1/membership" -> {
                    assertEquals(HttpMethod.Put, request.method)
                    respond("", HttpStatusCode.NoContent)
                }
                "/api/chat/rooms/room-1/details" -> respond(
                    """{"roomId":"room-1","name":"참여한 방","participants":[]}""",
                    headers = jsonHeaders,
                )
                else -> error("Unexpected URL " + request.url)
            }
        }.use { engine ->
            val chats = ChatListState(engine.testApi(), AppNavigation()) { error("Unexpected sign-out") }
            assertFailsWith<ApiException> { chats.createOrJoin(RoomAction.JOIN, "missing") }
            assertEquals(0, chats.revision)
            val room = chats.createOrJoin(RoomAction.JOIN, "room-1")
            assertEquals("room-1", room?.roomId)
            assertEquals(1, chats.revision)
        }
    }

    @Test
    fun membershipAndPollsUseServerVerbs() = runTest {
        val requests = mutableListOf<Pair<HttpMethod, String>>()
        MockEngine { request ->
            val path = request.url.encodedPath
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            requests.add(request.method to path)
            when (path) {
                "/api/chat/createRoom" -> {
                    assertEquals("스터디 & 독서", request.url.parameters["name"])
                    respond("""{"result":7}""", headers = jsonHeaders)
                }
                "/api/chat/rooms/room-1/membership" -> respond("""{"result":1}""", headers = jsonHeaders)
                "/api/chat/rooms/room-1/polls" -> {
                    if (request.method == HttpMethod.Post) {
                        val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                        assertEquals(24, body.getValue("durationHours").jsonPrimitive.content.toInt())
                        assertEquals(2, body.getValue("options").jsonArray.size)
                        respond("", HttpStatusCode.NoContent)
                    } else respond("""[{"id":11,"title":"언제 만날까요?","options":["월","금"],"counts":[1,4],"myChoice":1,"closed":false}]""", headers = jsonHeaders)
                }
                "/api/chat/rooms/room-1/polls/11/vote" -> {
                    assertEquals("""{"optionIndex":0}""", request.body.toByteArray().decodeToString())
                    respond("", HttpStatusCode.NoContent)
                }
                else -> error("Unexpected path $path")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(7L, api.createGroupChat("스터디 & 독서").result)
            api.setRoomMembership("room-1", join = true)
            api.createRoomPoll("room-1", ChatPollDraft("언제 만날까요?", listOf("월", "금"), 24))
            val poll = api.loadRoomPolls("room-1").single()
            assertEquals(1, poll.myChoice)
            assertEquals(listOf(1L, 4L), poll.counts)
            api.voteInRoomPoll("room-1", poll.id, 0)
            api.setRoomMembership("room-1", join = false)
        }
        assertEquals(listOf(HttpMethod.Post, HttpMethod.Put, HttpMethod.Post, HttpMethod.Get, HttpMethod.Put, HttpMethod.Delete), requests.map { it.first })
    }

    @Test
    fun roomSearchUsesSelectedDateBounds() = runTest {
        MockEngine { request ->
            assertEquals("/api/chat/messages/search", request.url.encodedPath)
            assertEquals("room-1", request.url.parameters["roomId"])
            assertEquals("C++", request.url.parameters["query"])
            assertNull(request.url.parameters["from"])
            assertEquals("2026-12-12", request.url.parameters["to"])
            respond("""[{"id":"r1","text":"C++","sentAt":"2026-12-12T02:30"}]""", headers = jsonHeaders)
        }.use { engine ->
            assertEquals("r1", engine.testApi().searchChat("room-1", " C++ ", "", "2026-12-12").hits.single().id)
        }
    }

    @Test
    fun shareRetryKeepsIdAndReadsVisiblePreviews() = runTest {
        val id = "98a3e757-cb61-4399-8bcd-621097a81df8"
        MockEngine { request ->
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api/chat/message/share-board" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertEquals("42", body.getValue("boardId").jsonPrimitive.content)
                    assertEquals("room-1", body.getValue("roomId").jsonPrimitive.content)
                    assertEquals(id, body.getValue("id").jsonPrimitive.content)
                    respond("""{"result":1,"id":"$id"}""", headers = jsonHeaders)
                }
                "/api/board/shared-previews" -> {
                    assertEquals("42,43", request.url.parameters["ids"])
                    respond("""[{"boardId":42,"author":"작가","content":"첫 글","thumbnailUrl":"/img/first.png"}]""", headers = jsonHeaders)
                }
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            repeat(2) { api.shareBoard(42, "room-1", id) }
            assertEquals(listOf(BoardPreview(42, "작가", "첫 글", "/img/first.png")), api.sharedPreviews(listOf(42, 43)))
        }
    }

    @Test
    fun voiceRequiresRoomHttpsAndHttpOnlyCookie() {
        val invitedUrl = chatRoomWebUrl("room-1", "invite&value")
        assertEquals("room-1", roomIdFromInvite(invitedUrl))
        assertEquals("room-1", roomIdFromInvite(" room-1 "))
        assertTrue("acceptAudioCall=invite%26value" in invitedUrl)
        assertTrue(isVoicePage(chatRoomWebUrl("room-1"), invitedUrl))
        assertFalse(isVoicePage(chatRoomWebUrl("room-2"), invitedUrl))
        assertNull(roomIdFromInvite("https://example.invalid/chat/chatRoom?roomId=room-1"))
        assertNull(roomIdFromInvite("https://$studyHost:444/chat/chatRoom?roomId=room-1"))
        assertNull(roomIdFromInvite("https://$studyHost/chat/chatRoom?roomId=room%2F1"))
        assertEquals("access_token=test; Path=/; Secure; HttpOnly; SameSite=Strict", studyAccessCookie("test"))
    }

    @Test
    fun incomingCallsDecodeInvitationType() = runTest {
        var index = 0
        MockEngine { request ->
            assertEquals("/api/chat/audio/incoming", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            when (index++) {
                0 -> respond("""{"callId":"one","roomId":"room-1","video":true}""", headers = jsonHeaders)
                1 -> respond("""{"callId":"two","roomId":"room-2"}""", headers = jsonHeaders)
                else -> respond("", HttpStatusCode.NoContent)
            }
        }.use { engine ->
            val api = engine.testApi()
            assertEquals("영상 통화", api.loadIncomingCall()?.mediaLabel)
            assertEquals("음성 통화", api.loadIncomingCall()?.mediaLabel)
            assertNull(api.loadIncomingCall())
        }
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
        assertEquals(12, reader.nextFrame()?.chatLimitNotice()?.retryAfter)
        assertNull(reader.nextFrame()?.chatLimitNotice())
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

    @Test
    fun chatRetryKeepsIdQuoteAndCheckedText() = runTest {
        for (result in listOf(1, -1, -2)) {
            var checks = 0
            val tokens = MemoryTokens()
            MockEngine { request ->
                checks++
                assertEquals(HttpMethod.Post, request.method)
                assertEquals("/api/chat/message/check", request.url.encodedPath)
                assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
                assertEquals("""{"message":"확인할 내용"}""", request.body.toByteArray().decodeToString())
                respond("""{"result":$result}""", if (result == 1) HttpStatusCode.OK else HttpStatusCode.Forbidden, jsonHeaders)
            }.use { engine ->
                val api = engine.testApi(tokens)
                val draft = api.prepareChatText("room", " 확인할 내용 ", "quoted", null)
                assertEquals(if (result == 1) "확인할 내용" else CENSORED_CHAT_TEXT, draft.request.message)
                assertEquals("quoted", draft.request.replyToId)
                assertSame(draft, api.prepareChatText("room", "확인할 내용", "quoted", draft))
                assertEquals(1, checks)
                assertEquals("test-access", tokens.accessToken())
            }
        }
    }

    @Test
    fun onlyChatSuspensionClearsSession() = runTest {
        for (status in listOf(HttpStatusCode.Forbidden, HttpStatusCode.TooManyRequests)) {
            val store = MemoryTokens()
            MockEngine { respond("""{"result":-3,"message":"서버 안내"}""", status, jsonHeaders) }.use { engine ->
                val api = engine.testApi(store)
                if (status == HttpStatusCode.Forbidden) {
                    assertFailsWith<ChatAccountSuspended> { api.prepareChatText("r", "테스트", null, null) }
                    assertNull(store.accessToken())
                    assertNull(store.refreshToken())
                } else {
                    val error = assertFailsWith<ApiException> { api.prepareChatText("r", "테스트", null, null) }
                    assertEquals(429, error.statusCode)
                    assertEquals("test-access", store.accessToken())
                }
            }
        }
        val store = MemoryTokens()
        MockEngine { respond("""{"message":"권한이 없습니다"}""", HttpStatusCode.Forbidden, jsonHeaders) }.use { engine ->
            assertFailsWith<ApiException> { engine.testApi(store).checkChatText("내용") }
            assertEquals("test-access", store.accessToken())
        }
    }

    @Test
    fun onlyMissingEchoGetsOneReceiptCheck() = runTest {
        val draft = SendChatMessageRequest("m1", "안녕", "TALK", "room-1")
        var reads = 0
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("""{"features":["chatReceipt"]}""", headers = jsonHeaders)
            reads++
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/api/chat/message/m1/receipt", request.url.encodedPath)
            assertEquals("room-1", request.url.parameters["roomId"])
            if (reads == 1) respond("""{"id":"m1","message":"안녕"}""", headers = jsonHeaders)
            else respond("", HttpStatusCode.NotFound)
        }.use { engine ->
            val api = engine.testApi()
            assertNull(api.confirmChatMessage(draft) { delay(7_999) })
            assertEquals(0, reads)
            assertEquals("m1", api.confirmChatMessage(draft) { awaitCancellation() }?.id)
            assertEquals(1, reads)
            val error = assertFailsWith<ApiException> { api.confirmChatMessage(draft) { awaitCancellation() } }
            assertTrue(error.message.orEmpty().contains("다시"))
            assertEquals(2, reads)
        }
    }

    @Test
    fun limitQueueRequiresServerSupport() = runTest {
        for (supported in listOf(true, false)) {
            var reads = 0
            MockEngine { request ->
                reads++
                assertEquals("/js/chat/chat.js", request.url.encodedPath)
                assertNull(request.headers[HttpHeaders.Authorization])
                respond(if (supported) "client.subscribe('/user/queue/request-limit', listener)" else "client.subscribe(room, listener)")
            }.use { engine ->
                val api = engine.testApi()
                repeat(2) { assertEquals(supported, api.hasChatLimitQueue()) }
            }
            assertEquals(1, reads)
        }
    }

    @Test
    fun historyMapsImagesByMessageId() = runTest {
        val engine = MockEngine { request ->
            assertEquals("/api/chat/load", request.url.encodedPath)
            assertEquals("room-1", request.url.parameters["roomId"])
            respond(
                """{"message":[{"id":"image-1","type":"IMAGE"}],"img":{"image-1":[{"imgSrc":"/img/chat.png","messageId":"image-1"}]},"nextCursor":2,"lastReadAt":"2026-12-02T19:00"}""",
                headers = jsonHeaders,
            )
        }
        try {
            val page = engine.testApi().loadChatPage("room-1")
            val message = page.message.single()
            assertEquals("IMAGE", message.type)
            assertEquals("/img/chat.png", page.img[message.id]?.single()?.imgSrc)
            assertEquals("2026-12-02T19:00", page.lastReadAt)
        } finally {
            engine.close()
        }
    }
}
