package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.session.RequestFailure
import com.kwanwoo.app.feature.hub.*
import com.kwanwoo.app.feature.member.sendBugReport
import com.kwanwoo.app.feature.studio.NoteRevision
import com.kwanwoo.app.feature.studio.NoteText
import com.kwanwoo.app.feature.studio.SharedDraft
import com.kwanwoo.app.feature.studio.TaskFields
import com.kwanwoo.app.feature.studio.noteRevision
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

    @Test fun homeUsesSavedOrderAndHiddenItems() = runTest {
        val paths = mutableListOf<String>()
        MockEngine { request ->
            val path = request.url.encodedPath
            paths += path
            when (path) {
                "/api/mobile/auth/me" -> respond(me, headers = jsonHeaders)
                "/api/member/hub" -> respond("""[{"title":"메모","items":[{"type":"MEMO","id":"1","label":"발표"}]}]""", headers = jsonHeaders)
                "/api/studio/discover" -> respond("""[{"title":"약속","items":[{"type":"MEETING","id":"room","label":"회의","messageId":"2"},
                    {"type":"VIDEO","id":"3","label":"영상"}]}]""", headers = jsonHeaders)
                "/api/studio/layout" -> respond("""{"order":[6,0,1,2,3,4,5],"hidden":[3]}""", headers = jsonHeaders)
                else -> error("unexpected path")
            }
        }.use { engine ->
            val response = engine.testApi().loadHub("")
            assertEquals(listOf("보던 영상", "다가오는 약속"), response.sections.map { it.title })
            assertEquals(listOf("3", "room"), response.sections.flatMap { section -> section.items.map { it.id } })
            assertFalse(response.partial)
            assertTrue("/api/studio/layout" in paths)
        }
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

    @Test fun sharedNoteStatusCanChangeWithoutARevisionOrLosingNewInput() = runTest {
        val draft = SharedDraft(NoteRevision(NoteText("원본", "처음"), 3))
        draft.input = NoteText("제목", "저장 요청")
        MockEngine { request ->
            assertEquals(HttpMethod.Put, request.method)
            respond("""{"version":4,"pending":true,"conflicted":false}""", headers = jsonHeaders)
        }.use { draft.save(it.testApi(), "/notes/23") }
        assertTrue(draft.base.pending)
        val typing = NoteText("제목", "이어 쓰는 중")
        draft.input = typing
        val saved = Json.parseToJsonElement(
            """{"title":"제목","content":"저장 요청","version":4,"pending":false}"""
        ).jsonObject.noteRevision()
        draft.receive(saved)
        assertTrue(draft.confirmed)
        assertFalse(draft.base.pending)
        assertEquals(typing, draft.input)
        assertNull(draft.latest)
        val conflicted = Json.parseToJsonElement(
            """{"title":"제목","content":"저장 요청","version":4,"pending":true,"conflicted":true}"""
        ).jsonObject.noteRevision()
        draft.receive(conflicted)
        assertTrue(assertNotNull(draft.latest).conflicted)
        assertEquals(typing, draft.input)
        assertEquals(conflicted, SharedDraft(conflicted).latest)
        draft.receive(saved)
        assertEquals(saved, draft.latest)
        assertEquals(typing, draft.input)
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
