package com.kwanwoo.app.feature.board

import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.data.BoardLoadResponse
import com.kwanwoo.app.data.RemoteBoard
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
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
