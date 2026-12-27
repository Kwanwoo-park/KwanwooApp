package com.kwanwoo.app.data

import com.kwanwoo.app.feature.todo.TodoDueFilter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readString
import kotlinx.serialization.json.Json

class TodoWidgetTest {
    @Test
    fun widgetRefreshKeepsOfflineDataAndClearsItOnAccountChange() = runTest {
        val folder = Path(SystemTemporaryDirectory, "widget-${Uuid.random()}")
        val file = Path(folder, "todos.json")
        val calls = mutableListOf<String>()
        var offline = false
        var reloads = 0
        MockEngine { request ->
            assertEquals("/api/todo", request.url.encodedPath)
            assertEquals("false", request.url.parameters["completed"])
            val due = request.url.parameters["due"]!!
            calls += due
            if (offline) return@MockEngine respond("", HttpStatusCode.ServiceUnavailable)
            val id = TodoDueFilter.valueOf(due).ordinal + 1
            val start = if (due == "TODAY") ""","startDate":"2026-12-10"""" else ""
            respond("""{"hasNext":false,"list":[{"id":$id,"content":"$due","completed":false,"dueDate":"2026-12-12"$start}]}""", headers = jsonHeaders)
        }.use { engine ->
            val host = MobileHost(MemoryTokens(), folder, { true }, HttpClient(engine)) { reloads++ }
            try {
                assertTrue(host.refreshWidget(7))
                val first = SystemFileSystem.source(file).buffered().use { it.readString() }
                val snapshot = Json.decodeFromString<TodoSnapshot>(first)
                assertEquals(7L, snapshot.memberId)
                assertEquals(TodoDueFilter.entries.map { it.name }, calls)
                assertEquals(calls, snapshot.items.map { it.title })
                assertEquals(WidgetPreview(snapshot.updated, calls, emptyList()), widgetPreview(folder, "2026-12-12"))
                assertEquals(WidgetPreview(snapshot.updated, emptyList(), calls), widgetPreview(folder, "2026-12-13"))
                assertEquals(WidgetPreview(snapshot.updated, emptyList(), emptyList()), widgetPreview(folder, "2026-12-09"))
                assertEquals(WidgetPreview(snapshot.updated, listOf("TODAY"), emptyList()), widgetPreview(folder, "2026-12-10"))
                assertEquals(WidgetPreview(snapshot.updated, listOf("TODAY"), emptyList()), widgetPreview(folder, "2026-12-11"))
                offline = true
                assertFalse(host.refreshWidget(7))
                assertEquals(first, SystemFileSystem.source(file).buffered().use { it.readString() })
                host.selectMember(8)
                assertFalse(SystemFileSystem.exists(file))
                assertNull(widgetPreview(folder, "2026-12-12"))
                offline = false
                assertTrue(host.refreshWidget(8))
                host.tokens.clear()
                assertFalse(SystemFileSystem.exists(file))
                assertEquals(4, reloads)
            } finally {
                host.clearWidget()
                SystemFileSystem.delete(folder, mustExist = false)
            }
        }
    }
}
