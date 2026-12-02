package com.kwanwoo.app.data

import com.kwanwoo.app.ui.isVoicePage
import com.kwanwoo.app.ui.voiceAccessCookie
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudyFeaturesApiTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val tokenStore = object : TokenStore {
        override fun accessToken() = "test-access"
        override fun refreshToken() = "test-refresh"
        override fun save(tokens: AuthTokens) = Unit
        override fun clear() = Unit
    }

    @Test
    fun roomMembershipAndVotingUseTheServerMethods() = runTest {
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
            val api = KwanwooApi(tokenStore, HttpClient(engine))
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
    fun voiceUsesRoomBoundHttpsNavigationAndAnHttpOnlyAccessCookie() {
        val invitedUrl = chatRoomWebUrl("room-1", "invite&value")
        assertEquals("room-1", roomIdFromInvitation(invitedUrl))
        assertEquals("room-1", roomIdFromInvitation(" room-1 "))
        assertTrue("acceptAudioCall=invite%26value" in invitedUrl)
        assertTrue(isVoicePage(chatRoomWebUrl("room-1"), invitedUrl))
        assertFalse(isVoicePage(chatRoomWebUrl("room-2"), invitedUrl))
        assertNull(roomIdFromInvitation("https://example.invalid/chat/chatRoom?roomId=room-1"))
        assertNull(roomIdFromInvitation("https://www.kwanwoo.site:444/chat/chatRoom?roomId=room-1"))
        assertNull(roomIdFromInvitation("https://www.kwanwoo.site/chat/chatRoom?roomId=room%2F1"))
        assertEquals("access_token=test; Path=/; Secure; HttpOnly; SameSite=Strict", voiceAccessCookie("test"))
    }

    @Test
    fun guestAppealRetainsTheVerificationSessionWithoutAnAccessToken() = runTest {
        val email = "member@example.invalid"
        MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertNull(request.headers[HttpHeaders.Authorization])
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals(email, body.getValue("email").jsonPrimitive.content)
            when (request.url.encodedPath) {
                "/api/appeal/verification/send" -> {
                    assertNull(request.headers[HttpHeaders.Cookie])
                    respond("""{"result":1}""", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("JSESSIONID=verification-session; Path=/; HttpOnly"),
                    ))
                }
                "/api/appeal/verification/verify" -> {
                    assertEquals("JSESSIONID=verification-session", request.headers[HttpHeaders.Cookie])
                    assertEquals("012345", body.getValue("code").jsonPrimitive.content)
                    respond("""{"result":1,"verificationToken":"verified"}""", headers = jsonHeaders)
                }
                "/api/appeal" -> {
                    assertEquals("verified", body.getValue("verificationToken").jsonPrimitive.content)
                    assertEquals("정정 요청", body.getValue("title").jsonPrimitive.content)
                    respond("""{"result":8}""", headers = jsonHeaders)
                }
                else -> error("Unexpected appeal request")
            }
        }.use { engine ->
            val guest = GuestAppeal(KwanwooApi(tokenStore, HttpClient(engine)))
            assertEquals(1L, guest.sendCode(email).result)
            val token = guest.verify(email, "012345")
            guest.submit(AppealDraft("정정 요청", "검토를 요청합니다", email = email, verificationToken = token))
        }
    }

    @Test
    fun followLookupContinuesAcrossTheBackendCursor() = runTest {
        val cursors = mutableListOf<String>()
        MockEngine { request ->
            assertEquals("/api/follow/following", request.url.encodedPath)
            assertEquals("me@example.invalid", request.url.parameters["email"])
            val cursor = requireNotNull(request.url.parameters["cursor"]).also { cursors.add(it) }
            val memberEmail = if (cursor == "0") "another@example.invalid" else "target@example.invalid"
            respond(
                """{"following":[{"id":22,"follower":{"email":"me@example.invalid"},"following":{"email":"$memberEmail"}}],"nextCursor":${if (cursor == "0") 2 else 0}}""",
                headers = jsonHeaders,
            )
        }.use { engine ->
            assertTrue(KwanwooApi(tokenStore, HttpClient(engine)).followsMember("me@example.invalid", "target@example.invalid"))
        }
        assertEquals(listOf("0", "1"), cursors)
    }

    @Test
    fun diaryUpdatesKeepImagesAndExplicitlySendAnEmptyImageListWhenRemoved() = runTest {
        val imageCounts = mutableListOf<Int>()
        MockEngine { request ->
            assertEquals(HttpMethod.Patch, request.method)
            assertEquals("/api/diary/update", request.url.encodedPath)
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals("33", body.getValue("id").jsonPrimitive.content)
            assertEquals("PRIVATE", body.getValue("visibility").jsonPrimitive.content)
            imageCounts.add(body.getValue("images").jsonArray.size)
            respond("""{"diary":{"id":33,"title":"오늘"}}""", headers = jsonHeaders)
        }.use { engine ->
            val api = KwanwooApi(tokenStore, HttpClient(engine))
            val draft = DiaryDraft(33, "오늘", "기록", BoardVisibility.PRIVATE, listOf(DiaryImage("/photos/today.png")))
            assertEquals(33L, api.saveDiary(draft).id)
            api.saveDiary(draft.copy(images = emptyList()))
        }
        assertEquals(listOf(1, 0), imageCounts)
    }

    @Test
    fun anAccountSettlementPreviewIsReadOnlyAndKeepsExactAmounts() = runTest {
        val requests = mutableListOf<HttpMethod>()
        val payload = """{"result":10,"settlement":{"terminatedAccount":"123","settlementAccount":"456","principal":9007199254740993,"interest":2,"settlementAmount":9007199254740995,"matured":true}}"""
        MockEngine { request ->
            requests.add(request.method)
            when (request.url.encodedPath) {
                "/api/account/123/termination-preview" -> assertEquals("456", request.url.parameters["settlementAccount"])
                "/api/account/123/terminate" -> assertEquals("""{"settlementAccount":"456"}""", request.body.toByteArray().decodeToString())
                else -> error("Unexpected settlement request")
            }
            respond(payload, headers = jsonHeaders)
        }.use { engine ->
            val api = KwanwooApi(tokenStore, HttpClient(engine))
            val estimate = api.previewAccountTermination("123", "456")
            assertEquals(9_007_199_254_740_995L, estimate.settlementAmount)
            assertEquals(listOf(HttpMethod.Get), requests)
            assertEquals(estimate, api.terminateAccount("123", "456"))
        }
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), requests)
    }

    @Test
    fun bookmarkMarkupKeepsNumericIDsEscapedTextAndServerPagination() {
        val page = parseSavedBoards("""
            <article class="card board-bookmark-card flex-row">
                <a href="/board/view?id=9004001001"><img src="/img/a.png?size=1&amp;q=2"></a>
                <strong>한 &amp; 박</strong>
                <button data-saved="true" data-board-bookmark="9004001001">저장 취소</button>
                <p class="board-bookmark-preview mb-0 mt-2">오늘 &lt;초안&gt; &#x1f44b;</p>
            </article>
            <nav aria-label="저장 게시글 페이지">
                <a class="btn" href="/board/bookmarks?page=1">다음</a>
            </nav>
        """.trimIndent(), page = 0)
        assertTrue(page.hasNext)
        assertEquals(SavedBoard(9_004_001_001, "한 & 박", "오늘 <초안> 👋", "/img/a.png?size=1&q=2"), page.entries.single())
    }

    @Test
    fun weekReviewUsesServerDatesAndPreservesDiaryLinks() {
        val review = parseWeekReview("""
            <main class="container todo-page">
              <h1 class="simple-page-title">나의 주간 회고</h1><p>2026-11-30 ~ 2026-12-06</p>
              <section class="todo-section mb-3">
                <span class="todo-count">1개</span>
                <li class="todo-row"><span>책 &amp; 메모</span><time class="todo-time">12-01 08:30</time></li>
              </section>
              <section class="todo-section">
                <span class="todo-count">1개</span>
                <li class="todo-row"><a href="/diary/write?id=45">주간 기록</a><time class="todo-time">12-02</time></li>
              </section>
            </main>
        """.trimIndent())
        assertEquals("2026-11-30 ~ 2026-12-06", review.period)
        assertEquals(WeekTodo("책 & 메모", "12-01 08:30"), review.todos.single())
        assertEquals(WeekDiary(45L, "주간 기록", "12-02"), review.diaries.single())
    }
}
