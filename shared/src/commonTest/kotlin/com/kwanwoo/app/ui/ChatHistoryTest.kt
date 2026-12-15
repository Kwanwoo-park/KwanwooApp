package com.kwanwoo.app.ui

import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.ChatMessageChange
import com.kwanwoo.app.data.ChatRoomEvent
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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
