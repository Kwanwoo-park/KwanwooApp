package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.feature.admin.*
import com.kwanwoo.app.feature.auth.*
import com.kwanwoo.app.feature.chat.ChatPoll
import com.kwanwoo.app.feature.games.*
import com.kwanwoo.app.feature.organizer.*
import com.kwanwoo.app.feature.video.*
import com.kwanwoo.app.ui.portfolioSlides
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Instant

class NativeFeaturesTest {
    private fun tokenHeaders(cookie: String) = headersOf(
        HttpHeaders.ContentType to listOf("application/json"),
        HttpHeaders.SetCookie to listOf("$cookie=proof; Path=/; Secure; HttpOnly"),
    )

    @Test fun verificationCookieFollowsOnlyTheExpectedRegistrationSteps() = runTest {
        var index = 0
        MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals(HttpMethod.Post, request.method)
            val cookie = request.headers[HttpHeaders.Cookie]
            when (index++) {
                0 -> {
                    assertEquals("/member/register/verify/send", request.url.encodedPath)
                    assertNull(cookie)
                    assertEquals("email=me%40example.test", request.body.toByteArray().decodeToString())
                    respond("", HttpStatusCode.Found, headersOf(
                        HttpHeaders.SetCookie to listOf("other=skip; Path=/", "JSESSIONID=step1; Path=/; HttpOnly"),
                        HttpHeaders.Location to listOf("/member/register/verify")))
                }
                1 -> {
                    assertEquals("/member/register/verify", request.url.encodedPath)
                    assertEquals("JSESSIONID=step1", cookie)
                    assertEquals("code=12345678", request.body.toByteArray().decodeToString())
                    respond("", HttpStatusCode.SeeOther, headersOf(
                        HttpHeaders.SetCookie to listOf("JSESSIONID=step2; Path=/"),
                        HttpHeaders.Location to listOf("/member/register")))
                }
                else -> {
                    assertEquals("/api/member/register", request.url.encodedPath)
                    assertEquals("JSESSIONID=step2", cookie)
                    respond("""{"result":1}""", headers = jsonHeaders)
                }
            }
        }.use { engine ->
            val session = EmailVerificationSession(engine.testApi())
            session.registration("/send", " me@example.test ")
            session.registration("", "12345678")
            session.completeRegistration("me@example.test", "example", "테스트", "", "2000-02-29")
        }
        assertEquals(3, index)
        assertTrue(validBirth("2000-02-29"))
        assertFalse(validBirth("2001-02-29"))
    }

    @Test fun signupRejectsOffsiteRedirectEvenWithSessionCookie() = runTest {
        MockEngine {
            respond("", HttpStatusCode.Found, headersOf(
                HttpHeaders.SetCookie to listOf("JSESSIONID=example; Secure"),
                HttpHeaders.Location to listOf("https://other.invalid/member/register/verify")))
        }.use {
            assertFailsWith<ApiException> { EmailVerificationSession(it.testApi()).registration("/send", "me@example.test") }
        }
    }

    @Test fun organizerDatesUseServerTimeAndOnlyClosedPollWinnersCanBeConfirmed() {
        val now = Instant.parse("2026-12-31T14:59:00Z")
        assertEquals("2027-01", monthAt("2026-12-31", 1))
        assertEquals("2025-12", monthAt("2026-01-01", -1))
        assertNull(plannedAt("2026-12-31", "23:59", now))
        assertNull(plannedAt("2027-01-01", "24:30", now))
        assertNull(plannedAt("2027-02-29", "10:00", now))
        assertEquals("2027-01-01T00:00", plannedAt("2027-01-01", "00:00", now))
        val poll = ChatPoll(1, "시간", listOf("아침", "낮", "저녁"), listOf(3L, 2L, 3L))
        assertTrue(poll.winners().isEmpty())
        assertEquals(listOf(0, 2), poll.copy(closed = true).winners())
        assertTrue(poll.copy(closed = true, counts = listOf(0, 0, 0)).winners().isEmpty())
        assertFailsWith<IllegalArgumentException> { roomPath("../private") }
    }

    @Test fun organizerActionsUseAuthenticatedJsonAndAnExplicitWriteHeader() = runTest {
        MockEngine { req ->
            assertEquals("/api/organizer/rooms/group-1/schedule", req.url.encodedPath)
            assertEquals("1", req.headers["X-Study-Action"])
            assertEquals("Bearer test-access", req.headers[HttpHeaders.Authorization])
            assertEquals("hello", Json.parseToJsonElement(req.body.toByteArray().decodeToString()).jsonObject["body"]?.jsonPrimitive?.content)
            respond("", HttpStatusCode.NoContent)
        }.use { engine ->
            engine.testApi().organize(roomPath("group-1") + "/schedule") { put("body", "hello"); put("at", "2027-01-01T00:00") }
        }
    }

    @Test fun catalogAndSavesUsePairedPlayerCredentials() = runTest {
        MockEngine { req ->
            if (req.method == HttpMethod.Get) {
                assertEquals("1", req.url.parameters["native"])
                assertEquals("2", req.url.parameters["id"])
                respond("""{"items":[],"pages":2,"page":1,"selected":{"id":2,"title":"제목"},"csrf":"ticket","savedIds":[2]}""",
                    headers = tokenHeaders("VIDEO-VIEW-CSRF"))
            } else {
                assertEquals("/recommendation/2/save", req.url.encodedPath)
                assertEquals("false", req.url.parameters["saved"])
                assertEquals("ticket", req.headers["X-XSRF-TOKEN"])
                assertEquals("VIDEO-VIEW-CSRF=proof", req.headers[HttpHeaders.Cookie])
                respond("", HttpStatusCode.NoContent)
            }
        }.use { engine ->
            val api = engine.testApi()
            val (page, token) = api.catalog(1, true, 2, false)
            assertEquals("제목", page.selected?.label)
            assertEquals(listOf(2), page.savedIds)
            api.videoAction(2, token, false)
        }
    }

    @Test fun playbackAllowsCanonicalProviderLinksAndSupportedHttpsFiles() {
        val youtube = VideoLink("https://www.youtube.com/watch?v=abcdef12345", "YouTube", "")
        assertEquals(youtube.url + "&t=55s", youtube.playback(55))
        assertNull(VideoLink("https://www.youtube.com.evil.test/watch?v=abcdef12345", "YouTube", "").playback(5))
        assertEquals("https://vimeo.com/12345#t=43s", VideoLink("https://vimeo.com/12345", "Vimeo", "").playback(43))
        assertNull(VideoLink("http://example.test/file.mp4", "동영상 파일", "").playback(0))
        assertNull(VideoLink("https://example.test/file.html", "동영상 파일", "").playback(0))
        assertEquals("https://example.test/file.mp4", VideoLink("https://example.test/file.mp4", "동영상 파일", "").playback(0))
    }

    @Test fun gameRecordsAreSubmittedAsMemberWithSessionSpecificCsrfOnly() = runTest {
        var step = 0
        MockEngine { req ->
            when (step++) {
                0 -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    assertEquals("/api/games/pairs/leaderboard", req.url.encodedPath)
                    respond("""{"leaders":[]}""", headers = jsonHeaders)
                }
                1 -> {
                    assertEquals("/api/games/csrf", req.url.encodedPath)
                    respond("""{"token":"game","headerName":"X-XSRF-TOKEN"}""", headers = tokenHeaders("GAMES-CSRF"))
                }
                else -> {
                    assertEquals("/api/games/pairs/record", req.url.encodedPath)
                    assertEquals(HttpMethod.Put, req.method)
                    assertEquals("game", req.headers["X-XSRF-TOKEN"])
                    assertEquals("GAMES-CSRF=proof", req.headers[HttpHeaders.Cookie])
                    assertEquals("Bearer test-access", req.headers[HttpHeaders.Authorization])
                    respond("""{"leaders":[],"weekly":{"start":"2026-12-14","leaders":[],"personal":{"rank":4,"score":12345}}}""", headers = jsonHeaders)
                }
            }
        }.use { engine ->
            val api = engine.testApi()
            api.standings(Game.PAIRS, false, 12345)
            assertEquals(4L, api.standings(Game.PAIRS, true, 12345).weekly?.personal?.rank)
        }
        assertEquals(3, step)
    }

    @Test fun adminQueriesKeepCursorAndCredentialsOutOfVisibleFields() = runTest {
        assertEquals("3", AdminQuery(Section.COMMITS, cursors = listOf("2", "3")).params()["page"])
        assertEquals("30", AdminQuery(Section.LOGS, cursors = listOf("30")).params()["beforeId"])
        assertEquals("true", AdminQuery(Section.APPEAL_LOG).params()["history"])
        MockEngine { req ->
            assertEquals("/admin/report/bugs", req.url.encodedPath)
            assertEquals("1", req.url.parameters["native"])
            respond("""{"token":"sensitive","list":[{"id":1,"nested":{"accessToken":"sensitive","title":"확인"}}],"totalPages":2}""",
                headers = tokenHeaders("ADMIN-BUG-CSRF"))
        }.use { engine ->
            val page = engine.testApi().adminPage(AdminQuery(Section.BUGS))
            assertNotNull(page.auth)
            assertFalse("token" in page.summary)
            val text = adminLines(page.rows.single()).joinToString()
            assertFalse("sensitive" in text)
            assertTrue("확인" in text)
            assertEquals("1", page.next(0))
            assertNull(page.next(1))
        }
    }

    @Test fun portfolioShowsReadableArticlesOnly() {
        val html = """<header>메뉴</header><article data-title="기능"><h2>제목</h2><p>검색 &amp; <b>저장</b></p></article>"""
        val slide = portfolioSlides(html).single()
        assertEquals("제목", slide.heading)
        assertEquals(listOf("검색 & 저장"), slide.lines)
    }
}
