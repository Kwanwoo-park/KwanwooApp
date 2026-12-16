package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.feature.board.BoardMatch
import com.kwanwoo.app.feature.board.BoardSearchGroup
import com.kwanwoo.app.feature.board.loadBoardMatches
import com.kwanwoo.app.feature.board.parseBoardMatches
import com.kwanwoo.app.feature.hub.loadHub
import com.kwanwoo.app.feature.memo.memoHistory
import com.kwanwoo.app.feature.notification.pushOption
import com.kwanwoo.app.feature.member.ProfileInfo
import com.kwanwoo.app.feature.member.loadProfileInfo
import com.kwanwoo.app.feature.member.sendBugReport
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class StudyFeaturesApiTest {
    @Test
    fun unsupportedFeaturesNeverSendRequestsEvenWhenOpenedFromAnOldMenu() = runTest {
        val paths = mutableListOf<String>()
        MockEngine { request ->
            paths.add(request.url.encodedPath)
            respond("{}", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.loadHub("") }
            assertFailsWith<ApiException> { api.memoHistory(7) }
            assertFailsWith<ApiException> { api.pushOption(null) }
            assertFailsWith<ApiException> { api.pushOption("joined", true) }
        }
        assertEquals(listOf("/api/mobile/auth/me"), paths)
    }

    @Test
    fun rolledBackRoutesAreSuppressedButDeletedItemsDoNotDisableOtherItems() = runTest {
        var hub = 0
        var previews = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["personalHub","memoHistory","pushPreferences"]}""", headers = jsonHeaders)
                "/api/member/hub" -> {
                    hub++
                    respond("", HttpStatusCode.NotFound)
                }
                "/api/mobile/push/preview" -> {
                    previews++
                    respond("", HttpStatusCode.NotFound)
                }
                "/api/memos/7/history", "/api/mobile/push/rooms/missing/mute" -> respond("", HttpStatusCode.NotFound)
                "/api/memos/8/history" -> respond(
                    """{"current":{"id":8,"title":"메모","content":"","color":"MINT","pinned":false,"version":2},"history":[]}""",
                    headers = jsonHeaders,
                )
                "/api/mobile/push/rooms/joined/mute" -> respond("""{"enabled":true}""", headers = jsonHeaders)
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.memoHistory(7) }
            assertEquals(8L, api.memoHistory(8).current.id)
            assertFailsWith<ApiException> { api.pushOption("missing") }
            assertTrue(api.pushOption("joined"))
            repeat(2) {
                assertFailsWith<ApiException> { api.loadHub("메모") }
                assertFailsWith<ApiException> { api.pushOption(null) }
            }
        }
        assertEquals(1, hub)
        assertEquals(1, previews)
    }

    @Test
    fun profileRooftopAndBoardResultsUseTheAdvertisedJsonRoutes() = runTest {
        MockEngine { request ->
            val response = when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> """{"features":["profileInfo","rooftopCount","boardMatches"]}"""
                "/api/mobile/profile" -> {
                    assertEquals("member@example.test", request.url.parameters["email"])
                    """{"followers":12,"following":4,"canTransfer":true}"""
                }
                "/api/mobile/rooftop/count" -> """{"count":7}"""
                "/api/mobile/board/matches" -> {
                    assertEquals("REPLY", request.url.parameters["group"])
                    assertEquals("1", request.url.parameters["page"])
                    assertEquals("true", request.url.parameters["savedOnly"])
                    assertEquals("검색", request.url.parameters["query"])
                    """[{"group":"REPLY","hits":[{"boardId":42,"author":"회원","text":"검색"}],"hasNext":true}]"""
                }
                else -> error("Unexpected HTML fallback")
            }
            respond(response, headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(ProfileInfo(12, 4, true), api.loadProfileInfo("member@example.test", false))
            assertEquals(7, api.loadRooftopCount())
            val result = api.loadBoardMatches("검색", true, BoardSearchGroup.REPLY, 1)!!.single()
            assertEquals(BoardMatch(42L, "회원", "검색"), result.hits.single())
            assertTrue(result.hasNext)
        }
    }

    @Test
    fun readsServerSelectedQuoteOnlyWhenSupported() = runTest {
        for (advertised in listOf(false, true)) {
            var attempts = 0
            MockEngine { request ->
                when (request.url.encodedPath) {
                    "/api/mobile/auth/me" -> respond(if (advertised) """{"features":["dailyQuote"]}""" else "{}", headers = jsonHeaders)
                    "/api/mobile/daily-quote" -> {
                        attempts++
                        assertEquals(HttpMethod.Get, request.method)
                        assertTrue(request.headers[HttpHeaders.Authorization]?.startsWith("Bearer ") == true)
                        respond(
                            """{"date":"2026-12-14","nextChangeAt":1797260400000,"text":"한 문장","author":"저자","source":"출처","url":"https://example.test/book","paraphrased":true}""",
                            headers = jsonHeaders,
                        )
                    }
                    else -> error("Unexpected request")
                }
            }.use { engine ->
                val quote = engine.testApi().loadDailyQuote()
                if (advertised) {
                    assertEquals(DailyQuote("2026-12-14", 1797260400000L, "한 문장", "저자", "출처", "https://example.test/book", true), quote)
                } else {
                    assertNull(quote)
                }
            }
            assertEquals(if (advertised) 1 else 0, attempts)
        }
    }

    @Test
    fun stopsRequestingAQuoteWhenServerRollsBack() = runTest {
        var attempts = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["dailyQuote"]}""", headers = jsonHeaders)
                "/api/mobile/daily-quote" -> {
                    attempts++
                    respond("", HttpStatusCode.NotFound)
                }
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            repeat(2) { assertNull(api.loadDailyQuote()) }
        }
        assertEquals(1, attempts)
    }

    @Test
    fun submitsOnlyBugDetailsWithTheSignedInSession() = runTest {
        var submissions = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["bugReports"]}""", headers = jsonHeaders)
                "/api/bug-reports" -> {
                    submissions++
                    assertEquals(HttpMethod.Post, request.method)
                    assertTrue(request.headers[HttpHeaders.Authorization]?.startsWith("Bearer ") == true)
                    val dto = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertEquals(setOf("title", "screen", "description"), dto.keys)
                    assertEquals("전송 실패", dto["title"]?.jsonPrimitive?.content)
                    assertEquals("채팅방", dto["screen"]?.jsonPrimitive?.content)
                    assertEquals("사진이 전송되지 않아요", dto["description"]?.jsonPrimitive?.content)
                    respond("", HttpStatusCode.NoContent)
                }
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.sendBugReport("  ", "", "내용") }
            api.sendBugReport(" 전송 실패 ", " 채팅방 ", " 사진이 전송되지 않아요 ")
        }
        assertEquals(1, submissions)
    }

    @Test
    fun skipsUnsupportedBugReportsAndStopsAfterAStaleFeature() = runTest {
        for (advertised in listOf(false, true)) {
            var attempts = 0
            MockEngine { request ->
                when (request.url.encodedPath) {
                    "/api/mobile/auth/me" -> respond(if (advertised) """{"features":["bugReports"]}""" else "{}", headers = jsonHeaders)
                    "/api/bug-reports" -> {
                        attempts++
                        respond("", HttpStatusCode.NotFound)
                    }
                    else -> error("Unexpected request")
                }
            }.use { engine ->
                val api = engine.testApi()
                repeat(2) { assertFailsWith<ApiException> { api.sendBugReport("제목", "", "내용") } }
            }
            assertEquals(if (advertised) 1 else 0, attempts)
        }
    }

    @Test
    fun missingAdvertisedEndpointIsSkippedForTheRestOfTheCacheWindow() = runTest {
        var jsonReads = 0
        var webReads = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["bookmarks"]}""", headers = jsonHeaders)
                "/api/mobile/bookmarks" -> {
                    jsonReads++
                    respond("", HttpStatusCode.NotFound)
                }
                "/board/bookmarks" -> {
                    webReads++
                    respond("<main>저장 게시글 페이지</main>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                }
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            api.loadSavedBoards(0)
            api.me()
            api.loadSavedBoards(1)
        }
        assertEquals(1, jsonReads)
        assertEquals(2, webReads)
    }

    @Test
    fun mobileReadsAndSearchUseJsonEndpoints() = runTest {
        var lookups = 0
        MockEngine { request ->
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            val json = when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> {
                    lookups++
                    """{"features":["bookmarks","weekReview","memberContact","transferRecipients"]}"""
                }
                "/api/mobile/bookmarks" -> """{"entries":[{"boardId":3,"author":"회원","content":"기록"}],"hasNext":true}"""
                "/api/mobile/week" -> """{"period":"이번 주","completedCount":5,"diaryCount":3,"todos":[{"content":"읽기","completedAt":"2026-12-09T12:30:00"}],"diaries":[{"id":3,"title":"일기","registerTime":"2026-12-09T13:00:00"}]}"""
                "/api/mobile/contact" -> """{"phone":"01012345678","birth":null}"""
                "/api/mobile/transfer/recipients" -> """[{"account":"0123456789","name":"회원","type":"입출금"}]"""
                "/api/board/search" -> {
                    assertEquals("dkssud", request.url.parameters["query"])
                    assertEquals("true", request.url.parameters["savedOnly"])
                    assertEquals("1", request.url.parameters["cursor"])
                    assertEquals("10", request.url.parameters["limit"])
                    """{"result":10,"nextCursor":0}"""
                }
                else -> error("Unexpected mobile read: ${request.url.encodedPath}")
            }
            respond(json, headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(3L, api.loadSavedBoards(0).entries.single().id)
            assertEquals("2026-12-09 12:30", api.loadWeekReview(0).todos.single().completedAt)
            assertNull(api.loadMemberContact().birth)
            assertEquals("0123456789", api.loadRecipients("member@example.invalid").single().account)
            assertEquals(0, api.searchPosts("dkssud", true, 1).nextCursor)
            assertEquals(1, lookups)
        }
    }

    @Test
    fun boardShowsRooftopCountAndSearchGroups() = runTest {
        val html = headersOf(HttpHeaders.ContentType, "text/html; charset=UTF-8")
        MockEngine { request ->
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("{}", headers = jsonHeaders)
                "/board/main" -> respond("""<a href="/playground">옥상 놀이터 <span>0명 접속 중</span></a>""", headers = html)
                "/board/search" -> {
                    assertEquals(mapOf("query" to "C++ & 글", "savedOnly" to "true", "group" to "REPLY", "page" to "1"),
                        request.url.parameters.entries().associate { it.key to it.value.single() })
                    respond("""
                        <section class="board-search-results" id="board-search-results">
                            <article class="board-match-card"><h2>답글</h2><ul>
                                <li><a href="/board/view?id=42"><strong>작성자 미상</strong><span>&lt;답글&gt; &amp; &#39;글&#39;</span></a></li>
                                <li><a href="/board/view?id=42"><strong>회원</strong><span>두 번째 답글</span></a></li>
                            </ul><a rel="next" href="/board/search?group=REPLY&amp;page=2">답글 더 보기</a></article>
                        </section>
                    """.trimIndent(), headers = html)
                }
                else -> error("Unexpected path")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(0, api.loadRooftopCount())
            val card = requireNotNull(api.loadBoardMatches("C++ & 글", true, BoardSearchGroup.REPLY, 1)).single()
            assertEquals(BoardSearchGroup.REPLY, card.group)
            assertEquals(listOf(BoardMatch(42, "작성자 미상", "<답글> & '글'"), BoardMatch(42, "회원", "두 번째 답글")), card.hits)
            assertTrue(card.hasNext)
        }
        assertTrue(parseBoardMatches("""<section id="board-search-results"><p>검색 결과가 없습니다.</p></section>""")!!.isEmpty())
        assertNull(parseBoardMatches("""<section id="board-search-results"></section><button id="board-search-more">더 보기</button>"""))
    }

    @Test
    fun legacyBoardFallbackSkipsRooftop() = runTest {
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("{}", headers = jsonHeaders)
                "/board/main" -> respond("""<a href="/games">미니게임</a>""")
                "/board/search" -> respond("", HttpStatusCode.NotFound)
                else -> error("Unexpected path")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertNull(api.loadRooftopCount())
            assertNull(api.loadBoardMatches("그림", false, null, 0))
        }
    }

    @Test
    fun bookmarksParseIdsTextAndPagination() {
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
}
