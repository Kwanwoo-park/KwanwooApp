package com.kwanwoo.app.data

import com.kwanwoo.app.ui.model.PostDiscussionState
import com.kwanwoo.app.ui.model.toUiPostComment
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.websocket.Frame
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudyApiTest {
    @Test
    fun mobileOAuthOnlyAcceptsTheAppCallback() {
        assertEquals(OAuthCallback("one+time"), parseOAuthCallback("kwanwooapp://oauth/callback?code=one%2Btime"))
        assertEquals(OAuthCallback(null), parseOAuthCallback("kwanwooapp://oauth/callback?error=denied"))
        assertNull(parseOAuthCallback("https://www.kwanwoo.site/oauth/callback?code=unrelated"))
        assertNull(parseOAuthCallback("kwanwooapp://oauth/other?code=unrelated"))
    }

    @Test
    fun favoritesMergeLatestFollowState() = runTest {
        val requested = mutableListOf<Int>()
        val pages = listOf(listOf(1, 2), listOf(2, 3), listOf(4))
        MockEngine { request ->
            assertEquals("/api/favorite/list", request.url.encodedPath)
            assertEquals("19", request.url.parameters["id"])
            assertEquals("2", request.url.parameters["limit"])
            val page = requireNotNull(request.url.parameters["cursor"]).toInt().also(requested::add)
            val list = pages[page].joinToString(",") { id -> """{"id":$id,"member":{"email":"member$id@example.invalid"}}""" }
            val cursor = if (page < pages.lastIndex) page + 2 else 0
            respond("""{"result":1,"totalCount":4,"nextCursor":$cursor,"list":[$list],"following":{"2":${page > 0}}}""", headers = jsonHeaders)
        }.use { engine ->
            val favorites = KwanwooApi(MemoryTokens(), HttpClient(engine)).loadFavorites(19, limit = 2)
            assertEquals(listOf(1L, 2L, 3L, 4L), favorites.list.map { it.id })
            assertEquals(true, favorites.following["2"])
        }
        assertEquals(listOf(0, 1, 2), requested)
        assertNull(nextPageIndex(2, 3))
        assertNull(nextPageIndex(0, Int.MIN_VALUE))
    }

    @Test
    fun commentsDecodeWithMissingAuthors() = runTest {
        MockEngine { request ->
            assertEquals("/api/comment/list", request.url.encodedPath)
            assertEquals("19", request.url.parameters["id"])
            assertEquals("0", request.url.parameters["cursor"])
            respond(
                """{"result":2,"totalCount":2,"nextCursor":0,"list":[
                    {"id":10,"comments":"첫 댓글","member":{"name":"작성자","email":"member@example.invalid"},"replyCount":3},
                    {"id":11,"comments":"둘째 댓글","member":null,"replyCount":1}
                ]}""",
                headers = jsonHeaders,
            )
        }.use { engine ->
            val comments = KwanwooApi(MemoryTokens(), HttpClient(engine)).loadComments(19).list.map { it.toUiPostComment() }
            assertEquals(listOf(3, 1), comments.map { it.replyCount })
            assertEquals("작성자", comments.first().author)
            assertEquals("member@example.invalid", comments.first().authorEmail)
            assertEquals("알 수 없는 회원", comments.last().author)
            assertEquals("", comments.last().authorEmail)
            assertEquals("둘째 댓글", comments.last().body)
        }
    }

    @Test
    fun discussionKeepsRepliesAndCommentCount() = runTest {
        var count = 0
        var replyRequests = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/comment/list" -> {
                    assertEquals("19", request.url.parameters["id"])
                    respond("""{"result":1,"totalCount":1,"list":[{"id":10,"comments":"댓글","replyCount":1,"member":{"name":"작성자"}}]}""", headers = jsonHeaders)
                }
                "/api/reply/list" -> {
                    replyRequests++
                    assertEquals("10", request.url.parameters["id"])
                    respond("""{"result":1,"totalCount":1,"list":[{"id":30,"reply":"@작성자 답글","member":{"name":"답글 작성자"},"commentMember":{"name":"작성자"}}]}""", headers = jsonHeaders)
                }
                "/api/reply/30" -> {
                    assertEquals(HttpMethod.Patch, request.method)
                    respond("""{"result":30}""", headers = jsonHeaders)
                }
                "/api/comment/delete" -> {
                    assertEquals(HttpMethod.Delete, request.method)
                    assertEquals("19", request.url.parameters["id"])
                    respond("""{"result":10}""", headers = jsonHeaders)
                }
                else -> error("Unexpected discussion request")
            }
        }.use { engine ->
            val discussion = PostDiscussionState(KwanwooApi(MemoryTokens(), HttpClient(engine)), 19, { change -> count = change(count) }) {
                error("Unexpected logout")
            }
            discussion.reload()
            assertEquals(1, count)
            discussion.toggleReplies(10)
            discussion.reload()
            assertTrue(discussion.comments.single().repliesExpanded)
            assertEquals("답글", discussion.comments.single().replies.single().body)
            discussion.toggleReplies(10)
            discussion.toggleReplies(10)
            assertEquals(1, replyRequests)
            assertNull(discussion.editItem(10, 30, "수정한 답글"))
            assertEquals("수정한 답글", discussion.comments.single().replies.single().body)
            assertNull(discussion.deleteItem(10, null))
            assertTrue(discussion.comments.isEmpty())
            assertEquals(0, count)
        }
    }

    @Test
    fun interruptedReplyLoadCanRetry() = runTest {
        val replyStarted = CompletableDeferred<Unit>()
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/comment/list" -> respond(
                    """{"result":1,"totalCount":1,"list":[{"id":10,"comments":"댓글","replyCount":1,"member":{"name":"작성자"}}]}""",
                    headers = jsonHeaders,
                )
                "/api/reply/list" -> {
                    if (replyStarted.complete(Unit)) awaitCancellation()
                    respond(
                        """{"result":1,"totalCount":1,"list":[{"id":30,"reply":"답글","member":{"name":"답글 작성자","email":"reply@example.invalid"},"commentMember":{"name":"작성자"}}]}""",
                        headers = jsonHeaders,
                    )
                }
                else -> error("Unexpected discussion request")
            }
        }.use { engine ->
            val discussion = PostDiscussionState(KwanwooApi(MemoryTokens(), HttpClient(engine)), 19, {}) {
                error("Unexpected logout")
            }
            discussion.reload()
            val firstLoad = async { discussion.toggleReplies(10) }
            replyStarted.await()
            assertTrue(discussion.comments.single().repliesLoading)
            firstLoad.cancelAndJoin()
            assertFalse(discussion.comments.single().repliesLoading)
            assertFalse(discussion.comments.single().repliesExpanded)
            discussion.reload()
            discussion.toggleReplies(10)
            val reply = discussion.comments.single().replies.single()
            assertEquals("reply@example.invalid", reply.authorEmail)
            assertEquals("답글 작성자", reply.author)
        }
    }

    @Test
    fun expiredTokenRefreshesBeforeRequest() = runTest {
        val paths = mutableListOf<String>()
        val claims = Base64.UrlSafe.encode("""{"exp":1}""".encodeToByteArray()).trimEnd('=')
        val store = MemoryTokens().apply { save(AuthTokens("header.$claims.signature", "old-refresh")) }
        MockEngine { request ->
            when (request.url.encodedPath.also(paths::add)) {
                "/api/mobile/auth/refresh" ->
                    respond("""{"result":1,"accessToken":"fresh","refreshToken":"rotated"}""", headers = jsonHeaders)
                "/api/mobile/auth/me" -> {
                    assertEquals("Bearer fresh", request.headers[HttpHeaders.Authorization])
                    respond("""{"name":"회원"}""", headers = jsonHeaders)
                }
                else -> error("Unexpected request")
            }
        }.use { engine ->
            assertEquals("회원", KwanwooApi(store, HttpClient(engine)).me().name)
        }
        assertEquals(listOf("/api/mobile/auth/refresh", "/api/mobile/auth/me"), paths)
        assertEquals("rotated", store.refreshToken())
    }

    @Test
    fun blockedApiKeepsMessageAndSession() = runTest {
        val store = MemoryTokens()
        MockEngine { request ->
            assertEquals("/api/mobile/auth/me", request.url.encodedPath)
            assertEquals(acceptLanguageValue(deviceLanguages()), request.headers[HttpHeaders.AcceptLanguage])
            respond(
                """{"result":-403,"message":"접속이 차단되었습니다"}""",
                HttpStatusCode.Forbidden,
                headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.ContentLanguage to listOf("ko")),
            )
        }.use { engine ->
            val failure = assertFailsWith<ApiException> { KwanwooApi(store, HttpClient(engine)).me() }
            assertEquals(403, failure.statusCode)
            assertEquals("접속이 차단되었습니다", failure.message)
            assertEquals("old-access", store.accessToken())
        }
    }

    @Test
    fun htmlReadersShowAccessDenial() = runTest {
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/collection/total") {
                return@MockEngine respond("", HttpStatusCode.NotFound)
            }
            assertEquals("/collection", request.url.encodedPath)
            assertEquals(acceptLanguageValue(deviceLanguages()), request.headers[HttpHeaders.AcceptLanguage])
            respond(
                """<html lang="ko"><body><main><h1 dir="auto">접속 제한 &amp; 안내</h1></main></body></html>""",
                HttpStatusCode.Forbidden,
                headersOf(HttpHeaders.ContentType to listOf("text/html;charset=UTF-8"), HttpHeaders.ContentLanguage to listOf("ko")),
            )
        }.use { engine ->
            val api = KwanwooApi(MemoryTokens(), HttpClient(engine))
            assertEquals("접속 제한 & 안내", assertFailsWith<ApiException> { api.loadCollectionTotal() }.message)
        }
        assertEquals("ko-KR, zh-Hant;q=0.9, en;q=0.8",
            acceptLanguageValue(listOf("ko-KR", "KO-kr", "zh-Hant", "und", "en")))
        assertTrue(isLocalizedDenial(403, "text/html;charset=UTF-8", "zh-Hant"))
        assertFalse(isLocalizedDenial(403, "text/html", null))
        assertFalse(isLocalizedDenial(403, "application/json", "ko"))
    }

    @Test
    fun concurrentUnauthorizedRefreshesOnce() = runTest {
        val store = MemoryTokens()
        val bothRequestsStarted = CompletableDeferred<Unit>()
        val requestCounts = Mutex()
        var expiredRequests = 0
        var refreshes = 0
        val engine = MockEngine { request ->
            when {
                request.url.encodedPath == "/api/mobile/auth/refresh" -> {
                    requestCounts.withLock { refreshes++ }
                    respond("""{"result":1,"accessToken":"new-access","refreshToken":"new-refresh"}""", headers = jsonHeaders)
                }
                request.headers[HttpHeaders.Authorization] == "Bearer old-access" -> {
                    requestCounts.withLock { if (++expiredRequests == 2) bothRequestsStarted.complete(Unit) }
                    bothRequestsStarted.await()
                    respond("""{"message":"expired"}""", HttpStatusCode.Unauthorized, jsonHeaders)
                }
                else -> {
                    assertEquals("Bearer new-access", request.headers[HttpHeaders.Authorization])
                    respond("""{"name":"회원"}""", headers = jsonHeaders)
                }
            }
        }
        try {
            val api = KwanwooApi(store, HttpClient(engine))
            val first = async { api.me() }
            val second = async { api.me() }
            assertEquals("회원", first.await().name)
            assertEquals("회원", second.await().name)
            assertEquals(1, refreshes)
            assertEquals("new-refresh", store.refreshToken())
        } finally {
            engine.close()
        }
    }

    @Test
    fun memoCsrfRetryKeepsKeyAndRenewsCookie() = runTest {
        var csrfRequests = 0
        var draftRequests = 0
        val operationKey = "8bcb98c2-aaf0-4446-945b-38224a955330"
        val engine = MockEngine { request ->
            assertEquals("Bearer old-access", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api/memos/csrf" -> {
                    csrfRequests++
                    respond(
                        """{"headerName":"X-XSRF-TOKEN","token":"masked-$csrfRequests"}""",
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("application/json"),
                            HttpHeaders.SetCookie to listOf("MEMOS-CSRF=raw-$csrfRequests; Path=/api; HttpOnly"),
                        ),
                    )
                }
                "/api/memos/9/draft" -> {
                    draftRequests++
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("masked-$draftRequests", request.headers["X-XSRF-TOKEN"])
                    assertEquals("MEMOS-CSRF=raw-$draftRequests", request.headers[HttpHeaders.Cookie])
                    val body = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
                    assertTrue(body.contains("\"operationKey\":\"$operationKey\""))
                    assertTrue(body.contains("\"version\":3"))
                    if (draftRequests == 1) {
                        respond("""{"code":"CSRF_INVALID","message":"refresh csrf"}""", HttpStatusCode.Forbidden, jsonHeaders)
                    } else {
                        respond("""{"version":4,"pending":true,"conflicted":false}""", headers = jsonHeaders)
                    }
                }
                else -> error("Unexpected request ${request.url.encodedPath}")
            }
        }
        try {
            val api = KwanwooApi(MemoryTokens(), HttpClient(engine))
            val result = api.saveMemoDraft(9, MemoRequest("제목", "내용", MemoColor.MINT, false, 3, operationKey = operationKey))
            assertEquals(4L, result.version)
            assertTrue(result.pending)
            assertEquals(2, csrfRequests)
            assertEquals(2, draftRequests)
        } finally {
            engine.close()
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
    fun chatHistoryDecodesImagesKeyedByMessageId() = runTest {
        val engine = MockEngine { request ->
            assertEquals("/api/chat/load", request.url.encodedPath)
            assertEquals("room-1", request.url.parameters["roomId"])
            respond(
                """{"message":[{"id":"image-1","type":"IMAGE"}],"img":{"image-1":[{"imgSrc":"/img/chat.png","messageId":"image-1"}]},"nextCursor":2,"lastReadAt":"2026-12-02T19:00"}""",
                headers = jsonHeaders,
            )
        }
        try {
            val page = KwanwooApi(MemoryTokens(), HttpClient(engine)).loadChatPage("room-1")
            val message = page.message.single()
            assertEquals("IMAGE", message.type)
            assertEquals("/img/chat.png", page.img[message.id]?.single()?.imgSrc)
            assertEquals("2026-12-02T19:00", page.lastReadAt)
        } finally {
            engine.close()
        }
    }

    @Test
    fun commentDeleteSeparatesBoardAndComment() = runTest {
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Delete, request.method)
            assertEquals("/api/comment/delete", request.url.encodedPath)
            assertEquals("9004001001", request.url.parameters["id"])
            assertEquals("""{"id":9004001002}""", request.body.toByteArray().decodeToString())
            respond("""{"result":9004001002}""", headers = jsonHeaders)
        }
        try {
            KwanwooApi(MemoryTokens(), HttpClient(engine)).deleteComment(9004001001, 9004001002)
        } finally {
            engine.close()
        }
    }

    @Test
    fun memoSettingsSendVersionWithoutText() = runTest {
        val engine = MockEngine { request ->
            if (request.url.encodedPath == "/api/memos/csrf") {
                respond(
                    """{"headerName":"X-XSRF-TOKEN","token":"masked"}""",
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("MEMOS-CSRF=raw; Path=/api; HttpOnly"),
                    ),
                )
            } else {
                assertEquals(HttpMethod.Patch, request.method)
                assertEquals("/api/memos/9/settings", request.url.encodedPath)
                assertEquals("MEMOS-CSRF=raw", request.headers[HttpHeaders.Cookie])
                val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                assertEquals(setOf("color", "pinned", "version", "operationKey"), body.keys)
                assertEquals("6", body.getValue("version").toString())
                respond("""{"id":9,"title":"기존 제목","content":"기존 본문","color":"MINT","pinned":true,"version":7}""", headers = jsonHeaders)
            }
        }
        try {
            val api = KwanwooApi(MemoryTokens(), HttpClient(engine))
            val memo = api.saveMemoSettings(9, MemoRequest("편집 중 제목", "편집 중 본문", MemoColor.MINT, true, 6, operationKey = "operation"))
            assertEquals("기존 본문", memo.content)
            assertEquals(7L, memo.version)
        } finally {
            engine.close()
        }
    }

    @Test
    fun boardPublishesTextAndPhotosTogether() = runTest {
        val bytes = "GIF89a\u0001\u0000photo".encodeToByteArray()
        val photo = cachePhoto(Buffer().apply { write(bytes) }, SystemTemporaryDirectory)
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/board/write", request.url.encodedPath)
            assertTrue(request.body.contentType.toString().startsWith("multipart/form-data;"))
            val multipart = request.body.toByteArray().decodeToString()
            assertTrue(Regex("name=\"?file\"?; filename=\"${photo.filename}\"").containsMatchIn(multipart))
            assertTrue(bytes.decodeToString() in multipart)
            assertTrue(Regex("name=\"?content\"?").containsMatchIn(multipart))
            assertTrue("본문" in multipart)
            assertTrue(Regex("name=\"?visibility\"?").containsMatchIn(multipart))
            assertTrue("PRIVATE" in multipart)
            assertTrue("publishId" in multipart)
            assertTrue("10ee8f7c-56a9-4cac-91f2-ff52ad080054" in multipart)
            respond("""{"result":17}""", headers = jsonHeaders)
        }
        try {
            val api = KwanwooApi(MemoryTokens(), HttpClient(engine))
            assertFailsWith<ApiException> { api.writePost("본문", BoardVisibility.PRIVATE, emptyList()) }
            assertFailsWith<ApiException> { api.writePost(" \n ", BoardVisibility.PRIVATE, listOf(photo)) }
            assertEquals(0, requests)
            assertEquals(17L, api.writePost("본문", BoardVisibility.PRIVATE, listOf(photo), "10ee8f7c-56a9-4cac-91f2-ff52ad080054"))
            assertEquals(1, requests)
        } finally {
            engine.close()
            photo.discard()
        }
    }

    @Test
    fun themeFollowsSystemAndSavesOverrides() {
        var stored: String? = null
        val preference = ThemePreference({ stored }) { stored = it }
        assertEquals(ThemeMode.SYSTEM, preference.load())
        assertTrue(preference.load().isDark(systemDark = true))
        preference.save(ThemeMode.LIGHT)
        assertEquals("LIGHT", stored)
        assertEquals(false, preference.load().isDark(systemDark = true))
        stored = "unknown"
        assertEquals(ThemeMode.SYSTEM, preference.load())
    }

    private class MemoryTokens : TokenStore {
        private var tokens: AuthTokens? = AuthTokens("old-access", "old-refresh")
        override fun accessToken(): String? = tokens?.accessToken
        override fun refreshToken(): String? = tokens?.refreshToken
        override fun save(tokens: AuthTokens) { this.tokens = tokens }
        override fun clear() { tokens = null }
    }

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
}
