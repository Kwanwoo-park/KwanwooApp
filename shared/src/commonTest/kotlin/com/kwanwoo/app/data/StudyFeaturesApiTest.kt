package com.kwanwoo.app.data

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
