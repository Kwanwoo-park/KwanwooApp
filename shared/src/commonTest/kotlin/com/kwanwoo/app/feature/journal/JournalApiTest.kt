package com.kwanwoo.app.feature.journal

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.collectionLink
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.WeekDiary
import com.kwanwoo.app.data.WeekTodo
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.loadCollectionTotal
import com.kwanwoo.app.data.loadSavedBoards
import com.kwanwoo.app.data.parseCollectionTotal
import com.kwanwoo.app.data.parseWeekReview
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.design.FeaturePagerState
import com.kwanwoo.app.feature.todo.TodoFrequency
import com.kwanwoo.app.feature.todo.TodoSource
import com.kwanwoo.app.feature.todo.createTodo
import com.kwanwoo.app.feature.todo.stopTodoSeries
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class JournalApiTest {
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
        assertEquals("$base/playground", collectionLink("/playground"))
        assertEquals("$base/playground", collectionLink("playground"))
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
            val draft = DiaryDraft(33, "오늘", "기록", listOf(DiaryImage("/photos/today.png")))
            assertEquals(33L, api.saveDiary(draft).id)
            api.saveDiary(draft.copy(images = emptyList()))
        }
        assertEquals(listOf(1, 0), imageCounts)
    }

    @Test
    fun weekReviewKeepsDatesAndDiaryLinks() {
        val review = parseWeekReview("""
            <main class="container todo-page">
              <h1 class="simple-page-title">나의 주간 회고</h1><p>2026-11-30 ~ 2026-12-06</p>
              <section class="todo-section mb-3">
                <span class="todo-count">3개</span>
                <li class="todo-row"><div><span>책 &amp; 메모</span><small class="todo-time">2026-11-28 ~ 2026-12-01</small></div><time class="todo-time">12-01 08:30</time></li>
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
            WeekTodo("책 & 메모", "12-01 08:30", period = "2026-11-28 ~ 2026-12-01"),
            WeekTodo("산책", "12-02 09:00", TodoFrequency.DAILY),
            WeekTodo("독서", "12-03 10:00", TodoFrequency.WEEKLY),
        ), review.todos)
        assertEquals(WeekDiary(45L, "주간 기록", "12-02"), review.diaries.single())
    }
}
