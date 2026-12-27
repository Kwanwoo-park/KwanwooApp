package com.kwanwoo.app.feature.todo

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.feature.organizer.Entry
import com.kwanwoo.app.feature.studio.calendarEntry
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class TodoPeriodTest {
    @Test
    fun createEditAndClearPeriodKeepTaskAndOriginalSource() = runTest {
        val bodies = mutableListOf<JsonObject>()
        MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                assertEquals("/api/todo/7", request.url.encodedPath)
                return@MockEngine respond("""
                    {"todo":{"id":7,"content":"준비","startDate":"2028-02-28","dueDate":"2028-03-01","completed":false}}
                """, headers = jsonHeaders)
            }
            val create = bodies.isEmpty()
            assertEquals(if (create) "/api/todo" else "/api/todo/7/due-date", request.url.encodedPath)
            assertEquals(if (create) HttpMethod.Post else HttpMethod.Patch, request.method)
            bodies += Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            respond("{}", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            api.createTodo(" 준비 ", "2028-03-01", TodoSource(boardId = 5), startDate = "2028-02-28")
            assertEquals("2028-02-28 ~ 2028-03-01", api.loadSelectedTodo(7).dateLabel)
            api.updateTodoDueDate(7, "2028-02-29", "2028-02-29")
            api.updateTodoDueDate(7, "2028-03-01")
            api.updateTodoDueDate(7, null)
        }
        val expected = listOf(
            """{"content":"준비","startDate":"2028-02-28","dueDate":"2028-03-01","boardId":5}""",
            """{"startDate":"2028-02-29","dueDate":"2028-02-29"}""",
            """{"startDate":null,"dueDate":"2028-03-01"}""",
            """{"startDate":null,"dueDate":null}""",
        ).map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(expected, bodies)
    }

    @Test
    fun rejectsIncompleteReversedAndRepeatingPeriodsLocally() = runTest {
        val first = "2028-02-28"
        val last = "2028-03-01"
        val seeded = TodoDates(first).switchType()
        assertEquals(first, seeded.start)
        assertNull(seeded.due)
        assertFalse(seeded.valid)
        assertTrue(seeded.copy(due = last).valid)
        assertEquals(TodoDates(last), seeded.copy(due = last).switchType())
        MockEngine { error("Invalid periods must not reach the server") }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.createTodo("준비", null, startDate = first) }
            assertFailsWith<ApiException> { api.createTodo("준비", last, frequency = TodoFrequency.DAILY, startDate = first) }
            assertFailsWith<ApiException> { api.updateTodoDueDate(7, first, last) }
        }
    }

    @Test
    fun onlyFirstVisibleDayRepresentsAnExpandedTaskAcrossMonths() {
        val dates = listOf("2028-02-28", "2028-02-29", "2028-03-01", "2028-03-02")
        val entries = dates.map { day ->
            Json.parseToJsonElement("""
                {"day":"$day","kind":"할 일","title":"준비","link":"/todo?task=7",
                "startDate":"2028-02-28","endDate":"2028-03-02"}
            """).jsonObject.calendarEntry()
        }
        assertEquals("2028-02-28", entries.single { it.visibleInOverview("2028-02-28") }.day)
        assertEquals("2028-03-01", entries.single { it.visibleInOverview("2028-03-01") }.day)
        assertTrue(entries.all { it.link == "/todo?task=7" && it.visibleInOverview(it.day) })
        assertTrue(Entry("2028-03-02", "일기", "산책").visibleInOverview("2028-03-01"))
    }
}
