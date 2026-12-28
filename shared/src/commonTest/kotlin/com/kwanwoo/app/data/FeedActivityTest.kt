package com.kwanwoo.app.data

import com.kwanwoo.app.feature.hub.*
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class FeedActivityTest {
    @Test fun searchHistoryChangesOnlyThroughExplicitActionsAndPublicSubmissions() = runTest {
        val changes = mutableListOf<Map<String, String>>()
        MockEngine { request ->
            assertEquals("/api/activity/history", request.url.encodedPath)
            if (request.method == HttpMethod.Post) {
                val data = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                changes += data.mapValues { it.value.jsonPrimitive.content }
            }
            val enabled = changes.lastOrNull()?.get("action") !in setOf(null, "DISABLE")
            respond("""{"available":true,"enabled":$enabled}""", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            assertFalse(api.searchHistory().enabled)
            assertTrue(api.searchHistory(HistorySetting.ENABLE).enabled)
            for (scope in HubScope.entries) api.recordSearch(scope, "검색어") { fail() }
            api.recordSearch(HubScope.ALL, "email@example.test") { fail() }
            assertTrue(api.searchHistory(HistorySetting.CLEAR).enabled)
            assertFalse(api.searchHistory(HistorySetting.DISABLE).enabled)
            assertEquals(listOf("ENABLE", "SEARCH", "SEARCH", "CLEAR", "DISABLE"), changes.map { it["action"] })
            assertEquals(listOf("검색어", "검색어"), changes.mapNotNull { it["query"] })
        }
    }

    @Test fun feedOpensOnlyServerReturnedIdentifiersAndUsesServerCalendar() = runTest {
        MockEngine { request ->
            val content = when (request.url.encodedPath) {
                "/api/activity/posts" -> {
                    assertEquals("PERSONAL", request.url.parameters["range"])
                    """[{"boardId":18,"author":"작성자","text":""}]"""
                }
                "/api/activity/people" -> """[{"id":9,"name":"회원","mutual":2}]"""
                "/api/activity/me" -> {
                    assertEquals("true", request.url.parameters["week"])
                    """{"BOARD":3}"""
                }
                "/api/activity/days" -> """{"month":"2028-02","days":[1,29]}"""
                else -> error("Unexpected path")
            }
            respond(content, headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val posts = assertIs<ActivityResult.Links>(api.loadActivity(ActivityRange.PERSONAL))
            assertEquals(HubItem("BOARD", "18", "작성자", "사진 게시글"), posts.items.single())
            val people = assertIs<ActivityResult.Links>(api.loadActivity(ActivityRange.PEOPLE))
            assertEquals(HubItem("MEMBER", "9", "회원", "공통 팔로우 2명"), people.items.single())
            assertEquals(ActivityResult.Counts(mapOf("BOARD" to 3L)), api.loadActivity(ActivityRange.THIS_WEEK))
            assertEquals(ActivityResult.Days("2028-02", setOf(1, 29)), api.loadActivity(ActivityRange.DAYS))
        }
    }
}
