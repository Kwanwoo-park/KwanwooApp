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
}
