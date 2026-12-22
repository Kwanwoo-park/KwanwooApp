package com.kwanwoo.app.feature.board

import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.core.storage.cachePhoto
import com.kwanwoo.app.data.BoardLoadResponse
import com.kwanwoo.app.data.RemoteBoard
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.ui.model.toUiPosts
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.serialization.json.Json

class BoardFeedTest {
    private val first = "2026-12-17T10:25:49.123456|21"
    private val second = "2026-12-17T10:25:49.123456|20"

    @Test
    fun retryKeepsTheExactAnchorAndRefreshStartsANewFeed() = runTest {
        val queries = mutableListOf<Pair<String, String?>>()
        val member = RemoteMember(9)
        fun page(id: Long, cursor: Int, before: String?) = BoardLoadResponse(
            result = 10, boards = listOf(RemoteBoard(id, member = member)), nextCursor = cursor, nextBefore = before,
        )
        val pages = listOf(
            page(21, 2, first),
            BoardLoadResponse(-10, message = "조회 실패"),
            page(20, 3, second),
            page(19, 0, null),
            page(22, 2, null),
            page(21, 0, null),
        )
        MockEngine { request ->
            assertEquals("/api/board/load", request.url.encodedPath)
            val params = request.url.parameters
            queries += requireNotNull(params["cursor"]) to params["before"]
            respond(Json.encodeToString(pages[queries.lastIndex]), headers = jsonHeaders)
        }.use { engine ->
            val feed = BoardState(engine.testApi(), AppNavigation(), backgroundScope, {}, { error, _ -> throw error })
            feed.loadFeed(false) {}
            feed.loadFeed(true) {}
            assertEquals("조회 실패", feed.appendError)
            assertEquals(listOf(21L), feed.posts.map { it.id })
            feed.loadFeed(true) {}
            assertNull(feed.appendError)
            feed.loadFeed(true) {}
            assertNull(feed.nextPage)
            feed.loadFeed(true) {}
            assertEquals(listOf(21L, 20L, 19L), feed.posts.map { it.id })

            feed.loadFeed(false) {}
            feed.loadFeed(true) {}
            assertEquals(listOf(22L, 21L), feed.posts.map { it.id })
            assertEquals(listOf(
                "0" to null, "1" to first, "1" to first, "2" to second, "0" to null, "1" to null,
            ), queries)
        }
    }

    @Test
    fun postManagementUsesMemberIdsAndSeparatesAdminRemovalFromOwnTrash() {
        val author = RemoteMember(7, email = "author@example.test")
        val post = BoardLoadResponse(10, listOf(RemoteBoard(42, member = author))).toUiPosts().single()
        assertNull(post.managementFor(null))
        assertNull(post.managementFor(author.copy(id = 8)))
        assertNull(post.copy(authorId = 0, memberEmail = "").managementFor(RemoteMember()))
        assertEquals(PostManagement.OWNER, post.managementFor(author.copy(role = "ADMIN")))
        assertEquals(PostManagement.OWNER, post.managementFor(author.copy(id = 0)))
        assertEquals(PostManagement.ADMIN, post.managementFor(RemoteMember(8, role = "ADMIN")))
    }

    @Test
    fun addingPhotosRefreshesDetailAndFeedWithoutRepostingTextOrRetryingTheUpload() = runTest {
        val photos = List(2) { index ->
            cachePhoto(Buffer().apply { write("GIF89a-test-$index".encodeToByteArray()) }, SystemTemporaryDirectory)
        }
        var uploads = 0
        val post = """{"id":42,"content":"원문","member":{"id":7}}"""
        try {
            MockEngine { request ->
                val json = when (request.url.encodedPath) {
                    "/api/board/load" -> """{"result":10,"boards":[$post]}"""
                    "/api/board/detail" -> {
                        val updated = if (uploads < 2) post else post.dropLast(1) +
                            ""","img":[{"imgSrc":"/a.gif"},{"imgSrc":"/b.gif"}]}"""
                        """{"board":$updated}"""
                    }
                    "/api/boardImg/save" -> {
                        assertEquals(HttpMethod.Post, request.method)
                        assertEquals("42", request.url.parameters["id"])
                        val payload = request.body.toByteArray().decodeToString()
                        photos.forEach { assertTrue(it.filename in payload) }
                        assertTrue(payload.indexOf("GIF89a-test-0") < payload.indexOf("GIF89a-test-1"))
                        assertFalse("원문" in payload)
                        if (++uploads == 1) """{"result":-1,"message":"저장 실패"}""" else """{"result":2}"""
                    }
                    else -> error("Unexpected URL " + request.url)
                }
                respond(json, headers = jsonHeaders)
            }.use { engine ->
                val nav = AppNavigation()
                val boards = BoardState(engine.testApi(), nav, backgroundScope, {}, { error, _ -> throw error })
                boards.loadFeed(false) {}
                nav.openPost(42)
                val page = assertNotNull(nav.postPage)
                boards.loadDetail(page)
                assertEquals("저장 실패", boards.addPhotos(page, photos))
                assertEquals(0, page.retry)
                assertNull(boards.addPhotos(page, photos))
                assertEquals(1, page.retry)
                boards.loadDetail(page)
                assertEquals(2, boards.posts.single().images.size)
                assertEquals(boards.posts.single(), page.detail?.post)
                nav.backFromPost()
                assertNotNull(boards.addPhotos(page, photos))
                assertEquals(2, uploads)
            }
        } finally {
            photos.forEach { it.discard() }
        }
    }

    @Test
    fun repeatedOrEmptyPagesStopAutomaticScrolling() {
        val cursor = BoardCursor(1, first)
        val post = RemoteBoard(21, member = RemoteMember(9))
        val page = BoardLoadResponse(10, listOf(post), 3, nextBefore = first)
        assertNull(cursor.next(page))
        assertNull(cursor.next(page.copy(boards = emptyList(), nextBefore = second)))
        assertNull(cursor.next(page.copy(nextCursor = 0, nextBefore = second)))
        assertEquals(BoardCursor(2), cursor.next(page.copy(nextBefore = null)))
    }

    @Test
    fun swappingAnEmojiKeepsTheCountAndUpdatesDetail() = runTest {
        val post = """{"id":42,"member":{"id":7}}"""
        MockEngine { request ->
            val response = when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> """{"id":3,"features":["memberStudio"]}"""
                "/api/board/load" -> """{"result":1,"boards":[$post],"reaction":{"42":"😂"},"like_count":{"42":3}}"""
                "/api/board/detail" -> """{"board":$post,"reaction":"😂","like_count":3}"""
                "/api/studio/reactions/board/42" -> {
                    assertEquals(HttpMethod.Put, request.method)
                    when (request.url.parameters["emoji"]) {
                        "👏" -> """{"mine":"👏","counts":{"👏":1,"❤️":2}}"""
                        "" -> """{"mine":null,"counts":{"❤️":2}}"""
                        else -> error("unexpected reaction")
                    }
                }
                else -> error("Unexpected URL " + request.url)
            }
            respond(response, headers = jsonHeaders)
        }.use { engine ->
            val nav = AppNavigation()
            val api = engine.testApi()
            api.me()
            val boards = BoardState(api, nav, backgroundScope, {}, { error, _ -> throw error })
            boards.loadFeed(false) {}
            assertEquals("😂", boards.posts.single().reaction)
            nav.openPost(42)
            val page = assertNotNull(nav.postPage)
            boards.loadDetail(page)
            assertNull(boards.setLiked(42, true))
            val pending = assertNotNull(boards.setReaction(42, "👏"))
            assertEquals(3, boards.posts.single().likeCount)
            pending.join()
            assertEquals("👏", page.detail?.post?.reaction)
            assertEquals(boards.posts.single(), page.detail?.post)
            assertNotNull(boards.setLiked(42, false)).join()
            assertFalse(boards.posts.single().liked)
            assertEquals(2, page.detail?.post?.likeCount)
        }
    }

    @Test
    fun aDoubleTapOnlyLikesAndTheServerCountReachesFeedAndDetail() = runTest {
        val post = """{"id":42,"member":{"id":7}}"""
        val likes = mutableListOf<HttpMethod>()
        val errors = mutableListOf<String?>()
        MockEngine { request ->
            val response = when (request.url.encodedPath) {
                "/api/board/load" -> """{"result":10,"boards":[$post],"like_count":{"42":3}}"""
                "/api/board/detail" -> """{"board":$post,"like_count":3}"""
                "/api/favorite/like", "/api/favorite/delete" -> {
                    assertEquals("42", request.url.parameters["id"])
                    likes += request.method
                    when (likes.size) {
                        1 -> """{"result":1,"liked":true,"count":17}"""
                        2 -> """{"result":-1,"message":"변경 실패"}"""
                        3 -> """{"result":1,"liked":true,"count":19}"""
                        else -> """{"result":1}"""
                    }
                }
                else -> error("Unexpected URL " + request.url)
            }
            respond(response, headers = jsonHeaders)
        }.use { engine ->
            val nav = AppNavigation()
            val boards = BoardState(engine.testApi(), nav, backgroundScope, {}, { error, _ -> errors += error.message })
            boards.loadFeed(false) {}
            nav.openPost(42)
            val page = assertNotNull(nav.postPage)
            boards.loadDetail(page)
            val pending = assertNotNull(boards.setLiked(42, true))
            assertNull(boards.setLiked(42, false))
            pending.join()
            assertTrue(boards.posts.single().liked)
            assertEquals(17, boards.posts.single().likeCount)
            assertEquals(boards.posts.single(), page.detail?.post)
            assertNull(boards.setLiked(42, true))
            assertNotNull(boards.setLiked(42, false)).join()
            assertEquals("변경 실패", errors.single())
            assertEquals(17, boards.posts.single().likeCount)
            assertNotNull(boards.setLiked(42, false)).join()
            assertTrue(boards.posts.single().liked)
            assertEquals(19, boards.posts.single().likeCount)
            assertNotNull(boards.setLiked(42, false)).join()
            assertFalse(boards.posts.single().liked)
            assertEquals(18, boards.posts.single().likeCount)
            assertEquals(boards.posts.single(), page.detail?.post)
            assertEquals(listOf(HttpMethod.Post, HttpMethod.Delete, HttpMethod.Delete, HttpMethod.Delete), likes)
        }
    }
}
