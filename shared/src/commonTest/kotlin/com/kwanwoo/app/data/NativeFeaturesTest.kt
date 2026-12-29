package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.time.monthAt
import com.kwanwoo.app.feature.admin.*
import com.kwanwoo.app.feature.auth.*
import com.kwanwoo.app.feature.chat.ChatPoll
import com.kwanwoo.app.feature.organizer.*
import com.kwanwoo.app.feature.video.*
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

    @Test fun unsavedVideoPreviewNeverUsesThePublishRoute() = runTest {
        MockEngine { req ->
            assertEquals("1", req.url.parameters["native"])
            if (req.method == HttpMethod.Get) {
                assertEquals("/admin/recommendation", req.url.encodedPath)
                respond("""{"items":[],"pages":0,"page":0,"csrf":"ticket"}""", headers = tokenHeaders("ADMIN-VIDEO-CSRF"))
            } else {
                assertEquals(HttpMethod.Post, req.method)
                assertEquals("/admin/recommendation/preview", req.url.encodedPath)
                assertEquals("ticket", req.headers["X-XSRF-TOKEN"])
                assertEquals("ADMIN-VIDEO-CSRF=proof", req.headers[HttpHeaders.Cookie])
                respond("""{"result":10,"id":0,"title":"미리보기"}""", headers = jsonHeaders)
            }
        }.use { engine ->
            val api = engine.testApi()
            val token = api.catalog(0, false, null, true).second
            val preview = api.previewMovie(token, buildJsonObject { put("id", 0); put("url", "https://example.test/file.mp4") })
            assertEquals("미리보기", preview.label)
        }
        assertEquals("3:25", durationText(205))
        assertEquals("1:02:03", durationText(3723))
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

    @Test fun adminQueriesKeepCursorAndCredentialsOutOfVisibleFields() = runTest {
        assertEquals("2", AdminQuery(Section.SESSIONS, cursors = listOf("1", "2")).params()["page"])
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
}
