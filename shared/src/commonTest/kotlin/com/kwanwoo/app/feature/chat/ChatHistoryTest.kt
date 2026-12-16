package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class ChatHistoryTest {
    private fun post(id: String) = ChatRoomEvent.Posted(RemoteChatMessage(id, message = "initial"))
    private fun edit(id: String) = ChatRoomEvent.Changed(ChatMessageChange(id, "UPDATED", "edited"))

    @Test
    fun earlyChangesAndReplaysNeverRestoreDeletedContent() = runTest {
        MockEngine { respond("{}", headers = jsonHeaders) }.use { engine ->
            val history = ChatHistory(engine.testApi(), "room", "me") {}
            var unread = 0
            suspend fun receive(event: ChatRoomEvent) = history.receive(event) { unread += it }
            history.loadLatest { error("Initial load must be silent") }
            receive(edit("a"))
            receive(post("a"))
            receive(post("a"))
            assertEquals("edited", history.messages["a"]?.body)
            receive(ChatRoomEvent.Changed(ChatMessageChange("b", "DELETED_FOR_ALL")))
            receive(edit("b"))
            receive(post("b"))
            receive(edit("b"))
            assertTrue(history.messages.getValue("b").deleted)
            assertEquals(1, unread)
        }
    }

    @Test
    fun olderMessagesUseChangingBoundariesEvenWhenNumericCursorRepeats() = runTest {
        val requests = mutableListOf<String?>()
        MockEngine { request ->
            val before = request.url.parameters["before"]
            requests.add(before)
            val id = when (before) {
                null -> "c"
                "date|c" -> "b"
                "date|b" -> "a"
                else -> null
            }
            val response = if (id == null) """{"nextCursor":0}""" else
                """{"message":[{"id":"$id"}],"before":"date|$id","nextCursor":2}"""
            respond(response, headers = jsonHeaders)
        }.use { engine ->
            val history = ChatHistory(engine.testApi(), "room", "me") {}
            history.loadLatest {}
            for (page in 1..3) {
                assertEquals(page, history.nextPage)
                history.loadOlder(page)
            }
            assertEquals(null, history.nextPage)
            assertEquals(listOf(null, "date|c", "date|b", "date|a"), requests)
            assertEquals(listOf("c", "b", "a"), history.ordered.map { it.id })
        }
    }

    @Test
    fun slowHistoryDoesNotBlockNewPostsOrUndoLiveEdits() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        MockEngine {
            started.complete(Unit)
            release.await()
            respond("""{"message":[{"id":"a","message":"old","edited":true},{"id":"c","message":"old"}]}""",
                headers = jsonHeaders)
        }.use { engine ->
            val history = ChatHistory(engine.testApi(), "room", "me") {}
            history.receive(post("a")) {}
            val loading = launch { history.loadLatest {} }
            started.await()
            try {
                history.receive(post("b")) {}
                history.receive(edit("a")) {}
                history.receive(edit("c")) {}
                assertEquals("initial", history.messages["b"]?.body)
                assertEquals("edited", history.messages["a"]?.body)
            } finally {
                release.complete(Unit)
            }
            loading.join()
            assertEquals("edited", history.messages["a"]?.body)
            assertEquals("edited", history.messages["c"]?.body)
        }
    }

    @Test
    fun staleHttpPagesCannotUndoSocketDeletions() = runTest {
        MockEngine {
            respond("""{"message":[{"id":"a","message":"old"},{"id":"b","message":"old"}]}""", headers = jsonHeaders)
        }.use { engine ->
            val history = ChatHistory(engine.testApi(), "room", "me") {}
            history.receive(post("a")) {}
            for (id in listOf("a", "b")) {
                history.receive(ChatRoomEvent.Changed(ChatMessageChange(id, "DELETED_FOR_ALL"))) {}
            }
            history.loadLatest { error("No visible new messages") }
            history.loadLatest { error("Repeated stale page") }
            assertEquals(2, history.messages.size)
            assertTrue(history.messages.values.all { it.deleted && it.body != "old" })
        }
    }

    @Test
    fun hiddenMessageStaysHiddenAcrossReceiptsHistoryAndQuotes() = runTest {
        MockEngine { request ->
            when (request.method) {
                HttpMethod.Delete -> respond("")
                else -> respond("""{"message":[{"id":"a","message":"hidden"}]}""", headers = jsonHeaders)
            }
        }.use { engine ->
            val history = ChatHistory(engine.testApi(), "room", "me") {}
            history.loadLatest {}
            history.delete("a", forEveryone = false, isAdmin = false)
            history.confirm(RemoteChatMessage("a"))
            history.receive(post("a")) { error("Unexpected replay") }
            history.loadLatest { error("Unexpected history") }
            assertTrue(history.isRemoved("a"))
            assertTrue(history.messages.isEmpty())
            assertEquals(404, assertFailsWith<ApiException> { history.referenceIndex("a") }.statusCode)
        }
    }

    @Test
    fun catchUpSkipsDuplicatesAndPreservesOriginalReadBoundary() = runTest {
        MockEngine { request ->
            val page = when (request.url.parameters["after"]) {
                null -> """{"message":[{"id":"a","registerTime":"2026-12-12T01:00:00"}],
                    "nextCursor":2,"lastReadAt":"2026-12-12T00:30:00"}"""
                "a" -> """{"message":[{"id":"b","registerTime":"2026-12-12T01:00:01"}],"hasMore":true}"""
                "b" -> """{"message":[{"id":"b","registerTime":"2026-12-12T01:00:01"},
                    {"id":"c","email":"me","registerTime":"2026-12-12T01:00:02"}]}"""
                else -> error("Unexpected cursor")
            }
            respond(page, headers = jsonHeaders)
        }.use { engine ->
            val confirmed = mutableListOf<String>()
            val history = ChatHistory(engine.testApi(), "room", "me") { confirmed.add(it) }
            var incoming = 0
            val latest = history.loadLatest { incoming += it }
            history.catchUpAfter(latest) { incoming += it }
            assertEquals(listOf("c", "b", "a"), history.ordered.map { it.id })
            assertEquals(listOf("c"), confirmed)
            assertEquals(1, incoming)
            assertEquals("a", history.unread)
            assertEquals(1, history.nextPage)
        }
    }
}
