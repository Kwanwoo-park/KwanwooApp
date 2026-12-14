package com.kwanwoo.app.data

import com.kwanwoo.app.ui.FeatureItems
import com.kwanwoo.app.ui.FeaturePagerState
import com.kwanwoo.app.ui.SiteCallbacks
import com.kwanwoo.app.ui.afterDeletion
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.io.encoding.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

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
    fun recurringTodoUsesSeriesRouteAndKeepsItsSource() = runTest {
        val paths = mutableListOf<String>()
        MockEngine { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["recurringTodos"]}""", headers = jsonHeaders)
                "/api/todo/series" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    val dto = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertEquals("독서", dto["content"]?.jsonPrimitive?.content)
                    assertEquals("2026-12-13", dto["dueDate"]?.jsonPrimitive?.content)
                    assertEquals("WEEKLY", dto["frequency"]?.jsonPrimitive?.content)
                    assertEquals("7", dto["boardId"]?.jsonPrimitive?.content)
                    respond("{}", headers = jsonHeaders)
                }
                "/api/todo/series/8" -> {
                    assertEquals(HttpMethod.Delete, request.method)
                    respond("{}", headers = jsonHeaders)
                }
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.createTodo("독서", null, frequency = TodoFrequency.WEEKLY) }
            api.createTodo(" 독서 ", "2026-12-13", TodoSource(boardId = 7), TodoFrequency.WEEKLY)
            api.stopTodoSeries(8)
        }
        assertEquals(listOf("/api/mobile/auth/me", "/api/todo/series", "/api/todo/series/8"), paths)
    }

    @Test
    fun oldServerSkipsUnsupportedRecurringWriteAndUsesWebDirectly() = runTest {
        val paths = mutableListOf<String>()
        MockEngine { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("{}", headers = jsonHeaders)
                "/board/bookmarks" -> respond("<main>저장 게시글 페이지</main>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.createTodo("독서", "2026-12-13", frequency = TodoFrequency.DAILY) }
            api.loadSavedBoards(0)
            api.loadSavedBoards(1)
        }
        assertEquals(listOf("/api/mobile/auth/me", "/board/bookmarks", "/board/bookmarks"), paths)
    }

    @Test
    fun defaultProfilePhotoUsesStaticImagePath() {
        val filename = "KakaoTalk_Photo_2023-04-14-21-36-15.jpeg"
        val base = KwanwooApi.BASE_URL
        val expected = "$base/img/$filename"

        assertEquals(expected, filename.profileImageUrl())
        assertEquals(expected, "/$filename".profileImageUrl())
        assertEquals(expected, "$base/$filename".profileImageUrl())
        assertEquals(expected, "/img/$filename".profileImageUrl())
        assertEquals(expected, expected.profileImageUrl())

        val uploaded = "https://images.example.invalid/profiles/member.jpeg"
        assertEquals(uploaded, uploaded.profileImageUrl())
        assertEquals("https://images.example.invalid/$filename", "https://images.example.invalid/$filename".profileImageUrl())
        assertEquals("", " ".profileImageUrl())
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
    fun gamesKeepMemberSessionAndRoute() = runTest {
        MockEngine { request ->
            assertEquals("/api/mobile/auth/me", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond("""{"email":"player@example.invalid","role":"USER"}""", headers = jsonHeaders)
        }.use { engine ->
            assertEquals("test-access", engine.testApi().openWebSession().token)
        }
        var wentBack = false
        var openedLogin = false
        var enteredRooftop = false
        var openedFeed = false
        val callbacks = SiteCallbacks(
            onLoading = {},
            onError = { error(it) },
            onPrompt = { error("Unexpected prompt") },
            onDownload = { error("Unexpected download") },
            onLogin = { openedLogin = true },
            onExternal = { error("Unexpected external navigation") },
            onBack = { wentBack = true },
            onRooftop = { enteredRooftop = true },
            onBoardHome = { openedFeed = true },
        )
        val base = KwanwooApi.BASE_URL
        assertTrue(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/games", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/playground", true))
        assertTrue(enteredRooftop)
        enteredRooftop = false
        assertFalse(callbacks.permitsPage(EmbeddedPage.ADMIN, "$base/playground", true))
        assertTrue(enteredRooftop)
        assertTrue(callbacks.permitsPage(EmbeddedPage.ROOFTOP, "$base/playground", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.ROOFTOP, "$base/board/main", true))
        assertTrue(openedFeed)
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "https://example.invalid/games", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/admin/administrator", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/", false))
        assertTrue(wentBack)
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/member/login?url=/games", true))
        assertTrue(openedLogin)
    }

    @Test
    fun gameRenewalStaysOnSameAccount() = runTest {
        val store = MemoryTokens()
        var refreshes = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"email":"first@example.invalid"}""", headers = jsonHeaders)
                "/api/mobile/auth/refresh" -> {
                    refreshes++
                    assertEquals("""{"refreshToken":"test-refresh"}""", request.body.toByteArray().decodeToString())
                    respond("""{"result":1,"accessToken":"renewed","refreshToken":"rotated"}""", headers = jsonHeaders)
                }
                "/api/mobile/auth/login" -> respond(
                    """{"result":1,"accessToken":"second","refreshToken":"second-refresh","member":{"email":"second@example.invalid"}}""",
                    headers = jsonHeaders,
                )
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi(store)
            val game = api.openWebSession()
            val renewed = api.renewWebSession(game)
            assertEquals("renewed", renewed.token)
            assertEquals(game.version, renewed.version)
            assertEquals("renewed", api.renewWebSession(game).token)
            api.login("second@example.invalid", "example")
            assertEquals(401, assertFailsWith<ApiException> { api.renewWebSession(game) }.statusCode)
            assertEquals("second", store.accessToken())
        }
        assertEquals(1, refreshes)
    }

    @Test
    fun gameTokenRenewsBeforeExpiry() {
        val claims = Base64.UrlSafe.encode("""{"exp":1200}""".encodeToByteArray()).trimEnd('=')
        val token = "header.$claims.signature"
        assertEquals(170_000L, gameRenewalDelayMs(token, nowSeconds = 1000))
        assertEquals(5_000L, gameRenewalDelayMs(token, nowSeconds = 1201))
        assertEquals(60_000L, gameRenewalDelayMs("unreadable", nowSeconds = 1000))
    }

    @Test
    fun appealEmailAllowsValidAliases() {
        assertTrue(isValidAppealEmail("First.Last+appeal@sub.example.invalid"))
        listOf("", "@", "member@", "@example.invalid", "member@@example.invalid", "mem ber@example.invalid",
            "member..name@example.invalid", "member@example..invalid", "member@-example.invalid",
            "${"a".repeat(65)}@example.invalid",
        ).forEach { address -> assertFalse(isValidAppealEmail(address), address) }
    }

    @Test
    fun guestAppealKeepsVerificationSession() = runTest {
        val email = "member@example.invalid"
        MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertNull(request.headers[HttpHeaders.Authorization])
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals(email, body.getValue("email").jsonPrimitive.content)
            when (request.url.encodedPath) {
                "/api/appeal/verification/send" -> {
                    assertNull(request.headers[HttpHeaders.Cookie])
                    respond("""{"result":1,"expiresInSeconds":300,"message":"차단된 계정의 이메일이라면 인증번호가 발송됩니다"}""", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("JSESSIONID=verification-session; Path=/; HttpOnly"),
                    ))
                }
                "/api/appeal/verification/verify" -> {
                    assertEquals("JSESSIONID=verification-session", request.headers[HttpHeaders.Cookie])
                    assertEquals("012345", body.getValue("code").jsonPrimitive.content)
                    respond("""{"result":1,"verificationToken":"verified","message":"이메일 인증이 완료되었습니다","appeals":[{"id":3,"title":"이전 상소","content":"본문","status":"REJECTED"}]}""", headers = jsonHeaders)
                }
                "/api/appeal" -> {
                    assertEquals("verified", body.getValue("verificationToken").jsonPrimitive.content)
                    assertEquals("정정 요청", body.getValue("title").jsonPrimitive.content)
                    assertEquals("검토를 요청합니다", body.getValue("content").jsonPrimitive.content)
                    assertFalse("sanctionId" in body)
                    respond("""{"result":8,"message":"상소문이 접수되었습니다","appeal":{"id":8,"title":"정정 요청","content":"검토를 요청합니다","status":"PENDING"}}""", headers = jsonHeaders)
                }
                else -> error("Unexpected appeal request")
            }
        }.use { engine ->
            val guest = GuestAppeal(engine.testApi())
            val receipt = guest.sendCode(email)
            assertEquals(300L, receipt.expiresInSeconds)
            assertEquals("차단된 계정의 이메일이라면 인증번호가 발송됩니다", receipt.message)
            val proof = guest.verify(email, "012345")
            assertEquals("이메일 인증이 완료되었습니다", proof.message)
            assertEquals("REJECTED", proof.appeals?.single()?.status)
            val result = guest.submit(AppealDraft("정정 요청", "검토를 요청합니다", email, proof.verificationToken))
            assertEquals(8L, result.result)
            assertEquals("검토를 요청합니다", result.appeal?.content)
            assertEquals("상소문이 접수되었습니다", result.message)
        }
    }

    @Test
    fun memberLoadsOwnAppealHistory() = runTest {
        MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/api/appeal/context", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond(
                """{"result":10,"memberEmail":"member@example.invalid","sanctions":[],"appeals":[{"id":8,"title":"정정 요청","content":"검토 요청","status":"PENDING"}]}""",
                headers = jsonHeaders,
            )
        }.use { engine ->
            val history = engine.testApi().loadAppealContext()
            assertEquals("member@example.invalid", history.memberEmail)
            assertEquals("PENDING", history.appeals.single().status)
        }
    }

    @Test
    fun diarySearchFollowsServerPagination() = runTest {
        val paths = mutableListOf<Pair<String, String>>()
        MockEngine { request ->
            val path = request.url.encodedPath
            val page = requireNotNull(request.url.parameters["page"])
            paths.add(path to page)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            if (path == "/api/diary/list") {
                assertNull(request.url.parameters["title"])
                val diaries = (1..30).joinToString(",") { """{"id":$it,"title":"일기 $it"}""" }
                respond("""{"diaries":[$diaries],"totalCount":31,"hasNext":true,"nextPage":1}""", headers = jsonHeaders)
            } else {
                assertEquals("/api/diary/search", path)
                assertEquals("첫 일기 & 기록", request.url.parameters["title"])
                val hasNext = page == "0"
                val ids = if (hasNext) 1..30 else 31..31
                val diaries = ids.joinToString(",") { """{"id":$it,"title":"검색 결과 $it"}""" }
                respond(
                    """{"diaries":[$diaries],"totalCount":31,"hasNext":$hasNext,"nextPage":${if (hasNext) 1 else 0}}""",
                    headers = jsonHeaders,
                )
            }
        }.use { engine ->
            val api = engine.testApi()
            val list = api.loadDiaries("", 0)
            assertEquals(30, list.diaries.size)
            assertEquals(31L, list.totalCount)
            val first = api.loadDiaries("첫 일기 & 기록", 0)
            assertTrue(first.hasNext)
            assertEquals(30, first.diaries.size)
            val last = api.loadDiaries("첫 일기 & 기록", first.nextPage)
            assertFalse(last.hasNext)
            assertEquals(31L, last.totalCount)
            assertEquals(31L, last.diaries.single().id)
        }
        assertEquals(listOf("/api/diary/list" to "0", "/api/diary/search" to "0", "/api/diary/search" to "1"), paths)
    }

    @Test
    fun collectionLoadsTotalAndLegacyLinks() = runTest {
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("""{"features":["collectionTotal"]}""", headers = jsonHeaders)
            assertEquals("/api/mobile/collection/total", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond("""{"total":64}""", headers = jsonHeaders)
        }.use { engine ->
            assertEquals(64L, engine.testApi().loadCollectionTotal())
        }
        assertEquals(0L, parseCollectionTotal("<label id='collection-count'>0</label>"))
        assertFailsWith<ApiException> { parseCollectionTotal("<h1>로그인</h1>") }

        val base = KwanwooApi.BASE_URL
        assertEquals("$base/portfolio/", collectionLink("/portfolio/"))
        assertEquals("$base/portfolio/", collectionLink("portfolio/"))
        assertEquals("https://example.invalid/item", collectionLink("//example.invalid/item"))
        assertEquals("http://example.invalid/item", collectionLink("http://example.invalid/item"))
        assertNull(collectionLink("javascript:alert(1)"))
        assertNull(collectionLink("https://user:password@example.invalid"))
    }

    @Test
    fun collectionPagesKeepSearchInput() = runTest {
        val query = "ㅅㄷㄴㅅ & %"
        val pages = mutableListOf<Int>()
        MockEngine { request ->
            assertEquals("/api/collection/load", request.url.encodedPath)
            assertEquals(query, request.url.parameters["query"])
            assertEquals("30", request.url.parameters["limit"])
            val page = requireNotNull(request.url.parameters["cursor"]).toInt().also(pages::add)
            val ids = ((page * 30 + 1)..(page * 30 + 30)).joinToString(",") { """{"id":$it}""" }
            respond("""{"result":10,"nextCursor":${if (page == 0) 2 else 0},"collection":[$ids]}""", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val first = api.loadCollection(0, query)
            val next = requireNotNull(first.nextPage(0))
            val last = api.loadCollection(next, query)
            assertEquals(30, last.collection.size)
            assertNull(last.nextPage(next))
        }
        assertEquals(listOf(0, 1), pages)
    }

    @Test
    fun collectionDeletionResumesShiftedPage() = runTest {
        val ids = (35L downTo 1L).toMutableList()
        val pages = mutableListOf<Int>()
        MockEngine { request ->
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api/collection/load" -> {
                    assertEquals("30", request.url.parameters["limit"])
                    val page = requireNotNull(request.url.parameters["cursor"]).toInt()
                    pages.add(page)
                    val items = ids.drop(page * 30).take(30).joinToString(",") { """{"id":$it}""" }
                    respond("""{"result":10,"nextCursor":${page + 2},"collection":[$items]}""", headers = jsonHeaders)
                }
                "/api/collection/delete" -> {
                    assertEquals(HttpMethod.Delete, request.method)
                    assertEquals("[35]", request.body.toByteArray().decodeToString())
                    ids.remove(35L)
                    respond("""{"result":1}""", headers = jsonHeaders)
                }
                else -> error("Unexpected collection request")
            }
        }.use { engine ->
            val api = engine.testApi()
            suspend fun loadPage(state: FeaturePagerState<RemoteCollection>) {
                assertTrue(state.load(requireNotNull(state.request), RemoteCollection::id, { error("Unexpected logout") }) { page ->
                    val result = api.loadCollection(page)
                    FeatureItems(result.collection, result.nextPage(page))
                })
            }

            val pager = FeaturePagerState<RemoteCollection>()
            loadPage(pager)
            assertEquals(1, pager.nextPage)
            api.deleteCollections(listOf(35L))
            val updated = pager.afterDeletion(setOf(35L))
            assertSame(pager.listState, updated.listState)
            assertEquals((34L downTo 6L).toList(), updated.entries.map { it.id })
            updated.loadMore()
            loadPage(updated)
            assertEquals(5L, updated.entries.last().id)
            updated.loadMore()
            loadPage(updated)
            assertEquals((34L downTo 1L).toList(), updated.entries.map { it.id })
            assertNull(updated.nextPage)
        }
        assertEquals(listOf(0, 0, 1), pages)
    }

    @Test
    fun collectionDeletionRequiresSuccess() = runTest {
        MockEngine { request ->
            assertEquals("/api/collection/delete", request.url.encodedPath)
            respond("""{"result":-1,"message":"삭제하지 못했습니다"}""", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val failure = assertFailsWith<ApiException> { api.deleteCollections(listOf(35L)) }
            assertEquals("삭제하지 못했습니다", failure.message)
        }
    }

    @Test
    fun recoveryKeepsMailSessionAndProof() = runTest {
        val email = "member@example.invalid"
        val paths = mutableListOf<String>()
        MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Authorization])
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals(email, body.getValue("email").jsonPrimitive.content)
            val path = request.url.encodedPath.also(paths::add)
            when (path) {
                "/api/mail/confirm" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond("""{"status":"ok","expiresInSeconds":300,"resendAfterSeconds":67}""", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("JSESSIONID=recovery-session; Path=/; Secure; HttpOnly"),
                    ))
                }
                "/api/mail/verify" -> {
                    assertEquals("JSESSIONID=recovery-session", request.headers[HttpHeaders.Cookie])
                    assertEquals("012345", body.getValue("code").jsonPrimitive.content)
                    respond("""{"status":"ok","verificationToken":"verified"}""", headers = jsonHeaders)
                }
                "/api/member/updatePassword" -> {
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("verified", body.getValue("verificationToken").jsonPrimitive.content)
                    assertEquals("example-password", body.getValue("password").jsonPrimitive.content)
                    respond("""{"result":7}""", headers = jsonHeaders)
                }
                else -> error("Unexpected recovery request $path")
            }
        }.use { engine ->
            val recovery = PasswordRecovery(engine.testApi())
            assertEquals(67L, recovery.send(email).resendAfterSeconds)
            val proof = requireNotNull(recovery.verify(email, "012345").verificationToken)
            recovery.change(email, "example-password", proof)
        }
        assertEquals(listOf("/api/mail/confirm", "/api/mail/verify", "/api/member/updatePassword"), paths)
    }

    @Test
    fun passwordChangeClearsSessionOnSuccess() = runTest {
        var accepted = false
        val store = MemoryTokens()
        MockEngine { request ->
            assertEquals(HttpMethod.Patch, request.method)
            assertEquals("/api/member/updatePassword/authenticated", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            assertEquals("refresh_token=test-refresh", request.headers[HttpHeaders.Cookie])
            if (accepted) respond("""{"result":7}""", headers = jsonHeaders)
            else respond("""{"message":"인증이 필요합니다"}""", HttpStatusCode.Forbidden, jsonHeaders)
        }.use { engine ->
            val api = engine.testApi(store)
            assertFailsWith<ApiException> { api.changePassword("example-password") }
            assertTrue(store.hasSession())
            accepted = true
            api.changePassword("example-password")
            assertFalse(store.hasSession())
        }
    }

    @Test
    fun recommendationsStayOnTheMemberPlayer() {
        val site = KwanwooApi.BASE_URL
        val page = EmbeddedPage.RECOMMENDATION
        assertEquals("recommendedVideo", MobileFeature.RECOMMENDED_VIDEO.key)
        assertTrue(page.authenticated)
        assertTrue(page.permits("$site/recommendation?embedded=true"))
        assertFalse(page.permits("$site/admin/recommendation"))
        assertFalse(page.permits("https://example.invalid/recommendation"))
        assertFalse(page.permits("$site/recommendation/other"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/recommendation"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/recommendation/remove"))
    }

    @Test
    fun downloadsRespectPagePermissions() {
        val site = KwanwooApi.BASE_URL
        val adminFile = "$site/api/admin/files/file_ab-123/download"
        val pdf = "$site/api/portfolio/pdf"
        assertTrue(EmbeddedPage.SIGN_UP.permits("$site/member/register/verify"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/menu"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/report/bugs?page=1"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/account/transactions?days=30&type=TRANSFER&page=1"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/system/incidents?days=30"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/system/incidents?status=4xx&page=1"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/system/incidents?status=5xx"))
        assertFalse(EmbeddedPage.PORTFOLIO.permits("$site/admin/administrator"))
        assertFalse(EmbeddedPage.ADMIN.permits("https://www.kwanwoo.site.example.invalid/admin/administrator"))
        assertNull(StudyFile.fromUrl(adminFile, EmbeddedPage.PORTFOLIO))
        assertTrue(requireNotNull(StudyFile.fromUrl(adminFile, EmbeddedPage.ADMIN)).admin)
        assertNull(StudyFile.fromUrl(pdf, EmbeddedPage.SIGN_UP))
        assertEquals(StudyFile.portfolioPdf, StudyFile.fromUrl(pdf, EmbeddedPage.PORTFOLIO))
        assertNull(StudyFile.fromUrl("https://example.invalid/api/portfolio/pdf", EmbeddedPage.PORTFOLIO))
        assertEquals("study.pdf", safeDownloadName("private\\examples/study.pdf", "backup.pdf"))
        assertEquals("backup.pdf", safeDownloadName("..", "backup.pdf"))
    }

    @Test
    fun onlyStudyRedirectsUpgradeToHttps() {
        val secure = secureStudyUrl("http://www.kwanwoo.site/member/register/verify?next=email%26code")
        assertEquals("/member/register/verify", secure?.encodedPath)
        assertEquals("email&code", secure?.parameters?.get("next"))
        assertTrue(EmbeddedPage.SIGN_UP.permits(requireNotNull(secure).toString()))
        assertNull(secureStudyUrl("http://www.kwanwoo.site:8080/member/register/verify"))
        assertNull(secureStudyUrl("http://example.invalid/member/register/verify"))
        assertNull(secureStudyUrl("//example.invalid/member/register/verify"))
    }

    @Test
    fun portfolioDownloadRejectsRedirects() = runTest {
        var requests = 0
        MockEngine { request ->
            requests++
            assertEquals("/api/portfolio/pdf", request.url.encodedPath)
            assertNull(request.headers[HttpHeaders.Authorization])
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.invalid/file.pdf"))
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(302, assertFailsWith<ApiException> { api.downloadStudyFile(StudyFile.portfolioPdf) }.statusCode)
        }
        assertEquals(1, requests)
    }

    @Test
    fun transferParsesAccountChoices() {
        val html = """
            <p class="account-page-description">이체할 상대 계좌를 선택해주세요</p>
            <form class="account-page-row" method="get" action="/account">
                <input type="hidden" name="tranName" value="김가람">
                <input type="hidden" name="tranAccount" value="0123456789">
                <div class="account-page-name">생활 &amp; 기록</div>
                <div class="account-type-badge">입출금</div>
            </form>
        """.trimIndent()
        assertEquals(TransferRecipient("0123456789", "생활 & 기록", "입출금"), parseRecipients(html).single())
    }

    @Test
    fun transferParsesRedirectWithoutHttp() = runTest {
        var requests = 0
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("{}", headers = jsonHeaders)
            requests++
            assertEquals("https", request.url.protocol.name)
            assertEquals("/account/transfer", request.url.encodedPath)
            assertEquals("example@example.invalid", request.url.parameters["email"])
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond("", HttpStatusCode.Found, headersOf(
                HttpHeaders.Location, "http://www.kwanwoo.site/account?tranAccount=0123456789&tranName=%EA%B0%80%EB%9E%8C",
            ))
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(TransferRecipient("0123456789", "가람", ""), api.loadRecipients("example@example.invalid").single())
        }
        assertEquals(1, requests)
    }

    @Test
    fun contactIgnoresPlaceholderBirthday() {
        val html = """
            <input type="text" id="phone" name="phone" value="010-1234-0000" required>
            <input type="date" id="birth" name="birth" value="1997-03-20">
        """.trimIndent()
        assertEquals(MemberContact("01012340000", "1997-03-20"), parseMemberContact(html))
        assertEquals(MemberContact("01012340000", null), parseMemberContact(html.replace("1997-03-20", "1900-01-01")))
    }

    @Test
    fun followLookupReadsNextPage() = runTest {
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
            assertTrue(engine.testApi().followsMember("me@example.invalid", "target@example.invalid"))
        }
        assertEquals(listOf("0", "1"), cursors)
    }

    @Test
    fun diarySavesImagesAndExplicitRemoval() = runTest {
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
            val api = engine.testApi()
            val draft = DiaryDraft(33, "오늘", "기록", BoardVisibility.PRIVATE, listOf(DiaryImage("/photos/today.png")))
            assertEquals(33L, api.saveDiary(draft).id)
            api.saveDiary(draft.copy(images = emptyList()))
        }
        assertEquals(listOf(1, 0), imageCounts)
    }

    @Test
    fun accountFieldsMatchServerJson() {
        val savings = AccountDraft(AccountKind.INSTALLMENT_SAVINGS, savingsSource = "001", acceptsAutoClose = true)
        val deposit = AccountDraft(AccountKind.TIME_DEPOSIT, timeDepositSource = "002")
        assertEquals(
            Json.parseToJsonElement("""{"accountType":"INSTALLMENT_SAVINGS","savingsSourceAccount":"001","autoTerminationAcknowledged":true}"""),
            Json.encodeToJsonElement(savings),
        )
        assertEquals(
            Json.parseToJsonElement("""{"accountType":"TIME_DEPOSIT","timeDepositSourceAccount":"002"}"""),
            Json.encodeToJsonElement(deposit),
        )

        val account = Json.decodeFromString<RemoteAccount>(
            """{"account":"003","annualInterestRatePercent":3.25,"savingsSourceAccount":"001","nextSavingsPaymentDate":"2027-01-15"}""",
        )
        assertEquals(3.25, account.annualRatePercent)
        assertEquals("001", account.savingsSource)
        assertEquals("2027-01-15", account.nextPaymentDate)
    }

    @Test
    fun settlementPreviewKeepsExactAmounts() = runTest {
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
            val api = engine.testApi()
            val estimate = api.previewSettlement("123", "456")
            assertEquals(9_007_199_254_740_995L, estimate.settlementAmount)
            assertEquals(listOf(HttpMethod.Get), requests)
            assertEquals(estimate, api.terminateAccount("123", "456"))
        }
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), requests)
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

    @Test
    fun weekReviewKeepsDatesAndDiaryLinks() {
        val review = parseWeekReview("""
            <main class="container todo-page">
              <h1 class="simple-page-title">나의 주간 회고</h1><p>2026-11-30 ~ 2026-12-06</p>
              <section class="todo-section mb-3">
                <span class="todo-count">3개</span>
                <li class="todo-row"><span>책 &amp; 메모</span><time class="todo-time">12-01 08:30</time></li>
                <li class="todo-row"><span>산책</span><small>매일 반복</small><time>12-02 09:00</time></li>
                <li class="todo-row"><span>독서</span><small>매주 반복</small><time>12-03 10:00</time></li>
              </section>
              <section class="todo-section">
                <span class="todo-count">1개</span>
                <li class="todo-row"><a href="/diary/write?id=45">주간 기록</a><time class="todo-time">12-02</time></li>
              </section>
            </main>
        """.trimIndent())
        assertEquals("2026-11-30 ~ 2026-12-06", review.period)
        assertEquals(listOf(
            WeekTodo("책 & 메모", "12-01 08:30"),
            WeekTodo("산책", "12-02 09:00", TodoFrequency.DAILY),
            WeekTodo("독서", "12-03 10:00", TodoFrequency.WEEKLY),
        ), review.todos)
        assertEquals(WeekDiary(45L, "주간 기록", "12-02"), review.diaries.single())
    }
}
