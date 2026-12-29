package com.kwanwoo.app.feature.memo

import com.kwanwoo.app.core.storage.MemoryDrafts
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
    @Test
    fun autosaveBoundsContinuousInputAndFlushesOnBackground() {
        val timer = MemoAutosave()
        val input = MemoInputState("제목", "입력", dirty = true, composing = false, foreground = true)
        assertEquals(1_000L, timer.delayMillis(input, 200))
        assertEquals(1_000L, timer.delayMillis(input.copy(content = "입력 중"), 3_000))
        assertEquals(200L, timer.delayMillis(input, 5_000))
        assertEquals(0L, timer.delayMillis(input.copy(composing = true), 5_201))
        assertEquals(0L, timer.delayMillis(input, 5_300))
        timer.reset()
        assertEquals(1_000L, timer.delayMillis(input, 5_500))
        assertEquals(0L, timer.delayMillis(input.copy(foreground = false), 5_600))
    }

    @Test
    fun colorFilterOnlySetsTheStartingColorForNewMemos() {
        MockEngine { error("Unexpected request") }.use { engine ->
            val api = engine.testApi()
            val fresh = MemoEditorState(api, null, null, initialColor = MemoColor.ROSE) {}
            assertEquals(MemoColor.ROSE, fresh.fields.color)
            assertFalse(fresh.dirty)
            assertEquals(initial.color, MemoEditorState(api, initial, null, initialColor = MemoColor.ROSE) {}.fields.color)
        }
    }

    private val initial = RemoteMemo(7, "제목", "내용", MemoColor.MINT, false, version = 4)

    @Test
    fun historyAndUnsavedInputCreateIndependentCopiesWithoutEditingTheOriginal() = runTest {
        MockEngine { error("Unexpected request") }.use { engine ->
            val editor = MemoEditorState(engine.testApi(), initial, null) {}
            editor.fields.body.edit { append(" 작성 중") }
            val comparison = MemoComparison(editor.fields)
            val previous = MemoSnapshot("이전", "예전 본문", "2026-12-17T10:05:00")
            comparison.load(MemoHistory(initial.copy(color = MemoColor.ROSE), listOf(previous)))
            assertEquals("현재 저장본", comparison.label(0))
            assertEquals("2026-12-17 10:05 · 이전", comparison.label(1))
            val request = comparison.copyRequest(comparison.entries[1])
            assertEquals("예전 본문", request.content)
            assertEquals(MemoColor.ROSE, request.color)
            assertFalse(request.pinned)
            assertNull(request.version)
            assertEquals(request, comparison.copyRequest(previous))
            val local = comparison.copyRequest(comparison.local)
            assertEquals("내용 작성 중", local.content)
            assertTrue(local.creationKey != request.creationKey)
            assertEquals(initial, editor.saved)
            assertTrue(editor.dirty)
        }
    }

    @Test
    fun interruptedEditSurvivesRestartWithoutCrossingAccountsOrOverwritingNewerVersions() = runTest {
        val store = MemoryDrafts()
        MockEngine { error("Recovery must not write to the server") }.use { engine ->
            val api = engine.testApi()
            val source = MemoDraft(store, 3, initial.id)
            val original = MemoEditorState(api, initial, null, source) {}
            original.fields = original.fields.copy(title = "작성 중", pinned = true)
            original.keepDraft()
            assertEquals("작성 중", MemoDraft.list(store, 3).single().label)
            assertTrue(MemoDraft.list(store, 4).isEmpty())
            assertNull(MemoDraft(store, 3, 8).read())
            val restored = MemoEditorState(api, initial, null, MemoDraft(store, 3, initial.id)) {}
            assertTrue(restored.hasRecovery)
            assertFalse(restored.canAutosave)
            assertFalse(restored.recoverAsCopy)
            restored.recover()
            assertEquals(initial, restored.saved)
            assertEquals("작성 중", restored.fields.title)
            assertTrue(restored.fields.pinned)
            val revised = initial.copy(title = "다른 기기에서 수정", version = 5)
            val copy = MemoEditorState(api, revised, null, source) {}
            assertTrue(copy.recoverAsCopy)
            copy.recover()
            assertNull(copy.saved)
            assertEquals("작성 중", copy.fields.title)
            copy.discardAndClose()
            copy.keepDraft()
            assertTrue(MemoDraft.list(store, 3).isEmpty())
        }
    }

    @Test
    fun newAndSharedDraftsAreIndependentAndWithdrawnWithTheirOwner() = runTest {
        val store = MemoryDrafts()
        MockEngine { error("Unexpected network request") }.use { engine ->
            val api = engine.testApi()
            for (source in listOf(null, "external")) {
                val editor = MemoEditorState(api, null, null, MemoDraft(store, 7, null, source)) {}
                editor.fields.body.edit { append(source ?: "새 글") }
                editor.keepDraft()
            }
            assertEquals(setOf("새 글", "external"), MemoDraft.list(store, 7).map { it.label }.toSet())
            store.clearMember(7)
            assertTrue(MemoDraft.list(store, 7).isEmpty())
        }
    }

    @Test
    fun delayedSaveCanBeCheckedAgainAfterPollingEnds() = runTest {
        val pending = initial.copy(pending = true)
        var reads = 0
        MockEngine {
            reads++
            respond("""{"version":4,"pending":${reads <= 30},"conflicted":false}""", headers = jsonHeaders)
        }.use { engine ->
            val editor = MemoEditorState(engine.testApi(), pending, null) {}
            editor.monitor(pending)
            assertTrue(editor.checkDelayed)
            assertTrue(editor.saved!!.pending)
            editor.monitor(pending)
            assertFalse(editor.checkDelayed)
            assertFalse(editor.saved!!.pending)
            assertEquals(31, reads)
        }
    }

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
            val store = MemoryDrafts()
            val draft = MemoDraft(store, 5, initial.id)
            var editor = MemoEditorState(engine.testApi(), initial, null, draft) {}
            editor.fields = editor.fields.copy(title = "변경")
            editor.save(MemoWrite.DRAFT)
            assertNotNull(editor.error)
            assertTrue(editor.dirty)
            assertFalse(editor.canAutosave)
            assertEquals(initial, editor.saved)

            editor = MemoEditorState(engine.testApi(), initial, null, draft) {}
            assertTrue(editor.hasRecovery)
            editor.recover()
            assertFalse(editor.canAutosave)
            editor.save(MemoWrite.DRAFT)
            assertNull(draft.read())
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
