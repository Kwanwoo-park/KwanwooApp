package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.session.RequestFailure
import com.kwanwoo.app.feature.hub.*
import com.kwanwoo.app.feature.member.sendBugReport
import com.kwanwoo.app.feature.studio.*
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class WorkspaceApiTest {
    private val me = """{"features":["personalHub","memberStudio","bugReports"]}"""
    private val trace = "01234567-89ab-cdef-0123-456789abcdef"

    @Test fun dashboardOrdersBothSourcesHidesBySectionAndSavesPreferences() = runTest {
        val layout = HubLayout(listOf(6, 2, 4, 3, 1, 0, 5), listOf(2))
        var put = false
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond(me, headers = jsonHeaders)
                "/api/member/hub" -> respond("""[{"title":"오늘 마감","items":[]},{"title":"내 메시지에 온 답장","items":[]}]""", headers = jsonHeaders)
                "/api/studio/discover" -> respond("""[{"title":"다가오는 약속","items":[]},{"title":"보던 영상","items":[]}]""", headers = jsonHeaders)
                "/api/studio/layout" -> {
                    assertEquals("native", request.headers["X-Study-Client"])
                    if (request.method == HttpMethod.Put) {
                        put = true
                        val data = Json.decodeFromString<HubLayout>(request.body.toByteArray().decodeToString())
                        assertEquals(listOf(2, 6, 4, 3, 1, 0, 5), data.order)
                        assertEquals(listOf(2), data.hidden)
                        respond("", status = HttpStatusCode.NoContent)
                    } else respond(Json.encodeToString(layout), headers = jsonHeaders)
                }
                else -> error("unexpected path")
            }
        }.use { engine ->
            val api = engine.testApi()
            val response = api.loadHub("")
            assertEquals(listOf("보던 영상", "다가오는 약속", "오늘 마감"), response.sections.map { it.title })
            assertEquals(layout, response.layout)
            assertFalse(response.partial)
            api.saveHomeLayout(layout.move(0, 1))
            assertTrue(put)
        }
        assertFailsWith<IllegalArgumentException> { layout.copy(order = listOf(1, 2, 3, 4, 5, 6, 6)) }
    }

    @Test fun scopeQueriesOnlyItsProviderAndAllKeepsPartialResults() = runTest {
        val calls = mutableListOf<Pair<String, String?>>()
        val term = "질문 & #1+"
        MockEngine { request ->
            val url = request.url
            if (url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond(me, headers = jsonHeaders)
            calls += url.encodedPath to url.parameters["scope"]
            assertEquals(term, url.parameters["query"])
            when (url.encodedPath) {
                "/api/member/hub" -> respond("""[{"title":"할 일","items":[]}]""", headers = jsonHeaders)
                "/api/studio/discover" -> if (url.parameters["scope"] == "ALL") {
                    respond("{}", HttpStatusCode.BadGateway, jsonHeaders)
                } else respond("""[{"title":"대화","items":[{"type":"CHAT","id":"joined","label":"글","messageId":"m1"}]}]""", headers = jsonHeaders)
                else -> error("unexpected path")
            }
        }.use { engine ->
            val api = engine.testApi()
            val chat = api.loadHub(term, HubScope.CHAT)
            assertEquals("m1", chat.sections.single().items.single().messageId)
            assertEquals("할 일", api.loadHub(term, HubScope.TODO).sections.single().title)
            val all = api.loadHub(term)
            assertTrue(all.partial)
            assertEquals("할 일", all.sections.single().title)
            assertEquals(listOf("/api/studio/discover" to "CHAT", "/api/member/hub" to "TODO",
                "/api/member/hub" to null, "/api/studio/discover" to "ALL"), calls)
        }
    }

    @Test fun requestIdIsOptionalAndExpiresAtOneDayAndLogout() = runTest {
        val failure = RequestFailure(500, trace, 10)
        assertFalse(failure.isRecent(9))
        assertTrue(failure.isRecent(86409))
        assertFalse(failure.isRecent(86410))
        val posts = mutableListOf<JsonObject>()
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond(me, headers = jsonHeaders)
                "/api/studio/focus" -> respond("{}", HttpStatusCode.InternalServerError, headersOf("X-Study-Request", trace))
                "/api/bug-reports" -> {
                    posts += Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    respond("", HttpStatusCode.NoContent)
                }
                "/api/mobile/auth/logout" -> respond("", HttpStatusCode.NoContent)
                else -> error("unexpected path")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.studio("/focus") }
            assertEquals(trace, api.recentFailure?.traceId)
            api.sendBugReport("제목", "", "설명")
            api.sendBugReport("제목", "", "설명", api.recentFailure?.traceId)
            assertFalse("traceId" in posts.first())
            assertEquals(trace, posts.last().str("traceId"))
            api.logout()
            assertNull(api.recentFailure)
        }
    }

    @Test fun sharedNoteRetriesReuseTheOperationKeyThenCompareLatestOnConflict() = runTest {
        val edits = mutableListOf<JsonObject>()
        val first = NoteRevision(NoteText("원본", "본문"), 3)
        val local = NoteText("제목", "내 내용")
        val draft = SharedDraft(first).apply { input = local }
        MockEngine { request ->
            assertEquals("/api/studio/notes/23", request.url.encodedPath)
            when (request.method) {
                HttpMethod.Put -> {
                    edits += Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    when (edits.size) {
                        1 -> respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                        2 -> respond("{}", HttpStatusCode.Conflict, jsonHeaders)
                        else -> respond("""{"version":5,"pending":false,"conflicted":false}""", headers = jsonHeaders)
                    }
                }
                HttpMethod.Get -> respond("""{"title":"최신","content":"다른 편집","version":4}""", headers = jsonHeaders)
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { draft.save(api, "/notes/23") }
            draft.save(api, "/notes/23")
            assertEquals(edits[0], edits[1])
            assertEquals(36, edits.first().str("operationKey").length)
            assertEquals(3L, edits.first().num("version"))
            assertEquals(local, draft.input)
            val latest = assertNotNull(draft.latest)
            assertEquals("다른 편집", latest.text.content)
            draft.resolve(latest, keep = true)
            draft.input = local.copy(content = "병합됨")
            draft.save(api, "/notes/23")
            assertNotEquals(edits.first().str("operationKey"), edits.last().str("operationKey"))
            assertEquals(4L, edits.last().num("version"))
            assertEquals("병합됨", edits.last().str("content"))
            assertEquals(5L, draft.base.version)
            assertFalse(draft.dirty)
        }
    }

    @Test fun studioSendsVersionedPatchAndSurfacesConflictWithoutRetrying() = runTest {
        var calls = 0
        MockEngine { request ->
            calls++
            assertEquals("/api/studio/tasks/7", request.url.encodedPath)
            assertEquals(HttpMethod.Patch, request.method)
            assertEquals("native", request.headers["X-Study-Client"])
            val data = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals(9L, data.num("revision"))
            assertEquals("DOING", data.str("state"))
            respond("""{"message":"다시 확인해 주세요."}""", HttpStatusCode.Conflict, jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val error = assertFailsWith<ApiException> {
                api.studio("/tasks/7", "PATCH", TaskFields("진행", 2, null, "DOING").payload(9, null, ""))
            }
            assertEquals(409, error.statusCode)
            assertEquals(1, calls)
        }
    }
}
