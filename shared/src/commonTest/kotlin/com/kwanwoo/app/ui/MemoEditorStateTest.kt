package com.kwanwoo.app.ui

import com.kwanwoo.app.data.MemoColor
import com.kwanwoo.app.data.RemoteMemo
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MemoEditorStateTest {
    private val initial = RemoteMemo(7, "제목", "내용", MemoColor.MINT, false, version = 4)

    @Test
    fun failedDraftRetriesTheOriginalOperation() = runTest {
        val requests = mutableListOf<String>()
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/memos/csrf" -> respond(
                    """{"headerName":"X-XSRF-TOKEN","token":"proof"}""",
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("MEMOS-CSRF=fake; Path=/api"),
                    ),
                )
                "/api/memos/7/draft" -> {
                    requests += request.body.toByteArray().decodeToString()
                    if (requests.size == 1) respond("", HttpStatusCode.ServiceUnavailable)
                    else respond("""{"version":5,"pending":true,"conflicted":false}""", headers = jsonHeaders)
                }
                else -> error("Unexpected URL " + request.url)
            }
        }.use { engine ->
            val editor = MemoEditorState(engine.testApi(), initial, null) {}
            editor.fields = editor.fields.copy(title = "변경")
            editor.save(MemoWrite.DRAFT)
            assertNotNull(editor.error)
            assertTrue(editor.dirty)
            assertFalse(editor.canAutosave)
            assertEquals(initial, editor.saved)

            editor.save(MemoWrite.DRAFT)
            assertEquals(2, requests.size)
            assertEquals(requests.first(), requests.last())
            assertNull(editor.error)
            assertFalse(editor.dirty)
            assertTrue(editor.canAutosave)
            assertEquals(initial.copy(title = "변경", version = 5, pending = true), editor.saved)
        }
    }

    @Test
    fun changedRemoteVersionBlocksWritesUntilReload() = runTest {
        val pending = initial.copy(pending = true)
        val paths = mutableListOf<String>()
        MockEngine { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/memos/7/status" -> respond("""{"version":6,"pending":false,"conflicted":false}""", headers = jsonHeaders)
                "/api/memos/7" -> respond(
                    """{"id":7,"title":"다른 기기","content":"새 내용","color":"ROSE","pinned":true,"version":6}""",
                    headers = jsonHeaders,
                )
                else -> error("Unexpected URL " + request.url)
            }
        }.use { engine ->
            val editor = MemoEditorState(engine.testApi(), pending, null) {}
            editor.fields = editor.fields.copy(title = "수정 중")
            editor.monitor(pending)
            assertTrue(editor.conflict)
            assertFalse(editor.canAutosave)
            editor.save(MemoWrite.SAVE)
            assertEquals("수정 중", editor.fields.title)
            assertEquals(listOf("/api/memos/7/status"), paths)

            editor.showDialog(MemoDialog.RELOAD)
            editor.reload()
            assertEquals(listOf("/api/memos/7/status", "/api/memos/7"), paths)
            assertNull(editor.dialog)
            assertFalse(editor.conflict)
            assertFalse(editor.dirty)
            assertEquals("다른 기기", editor.fields.title)
            assertEquals("새 내용", editor.fields.content)
            assertEquals(MemoColor.ROSE, editor.fields.color)
            assertTrue(editor.fields.pinned)
        }
    }
}
