package com.kwanwoo.app.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

class PushActionTest {
    @Test
    fun actionsAreCapabilityGatedAndOnlyPostedForValidInput() = runTest {
        // Ktor handles calls outside the test scheduler. Use a real clock for the platform deadline.
        withContext(Dispatchers.Default) {
            val actions = mutableListOf<JsonObject>()
            MockEngine { request ->
                when (request.url.encodedPath) {
                    "/api/mobile/auth/me" -> respond("""{"id":9,"features":["organizer"]}""", headers = jsonHeaders)
                    "/api/organizer/notifications/7" -> {
                        assertEquals(HttpMethod.Post, request.method)
                        assertEquals("1", request.headers["X-Study-Action"])
                        actions += Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                        respond("", HttpStatusCode.NoContent)
                    }
                    else -> error("Unexpected path")
                }
            }.use { engine ->
                val host = MobileHost(MemoryTokens(), null, { false }, HttpClient(engine)) {}
                assertFalse(host.respondToPush("7", "REPLY", "   "))
                assertFalse(host.respondToPush("7", "REPLY", "x".repeat(256)))
                assertFalse(host.respondToPush("0", "DONE", null))
                assertFalse(host.respondToPush("7", "OTHER", null))
                assertTrue(host.respondToPush("7", "REPLY", "한글 답장"))
                assertTrue(host.respondToPush("7", "HOUR", null))
                assertEquals(listOf("REPLY", "HOUR"), actions.map { it.getValue("action").jsonPrimitive.content })
                assertEquals("한글 답장", actions.first().getValue("text").jsonPrimitive.content)
                assertEquals(2, actions.map { it.getValue("key") }.distinct().size)
                host.tokens.clear()
                assertFalse(host.respondToPush("7", "DONE", null))
            }
        }
    }

    @Test
    fun olderDeploymentsReceiveNoActionRequest() = runTest {
        // Ktor handles calls outside the test scheduler. Use a real clock for the platform deadline.
        withContext(Dispatchers.Default) {
            val paths = mutableListOf<String>()
            MockEngine { request ->
                paths += request.url.encodedPath
                respond("""{"id":9}""", headers = jsonHeaders)
            }.use { engine ->
                val host = MobileHost(MemoryTokens(), null, { false }, HttpClient(engine)) {}
                assertFalse(host.respondToPush("7", "TOMORROW", null))
                assertEquals(listOf("/api/mobile/auth/me"), paths)
            }
        }
    }
}
