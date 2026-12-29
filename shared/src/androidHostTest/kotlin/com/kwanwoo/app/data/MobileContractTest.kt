package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.feature.account.transferReceipt
import com.kwanwoo.app.feature.board.BoardSearchGroup
import com.kwanwoo.app.feature.board.loadBoardMatches
import com.kwanwoo.app.feature.chat.adminRoomPage
import com.kwanwoo.app.feature.chat.searchChat
import com.kwanwoo.app.feature.member.loadProfileInfo
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MobileContractTest {
    private val spec = checkNotNull(javaClass.getResourceAsStream("/mobile.openapi.json"))
        .bufferedReader().use { Json.parseToJsonElement(it.readText()) }
    private val paths = spec.jsonObject.getValue("paths").jsonObject
    private val features = paths.values.flatMap { path ->
        path.jsonObject.values.flatMap { operation ->
            operation.jsonObject["x-mobile-features"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
        }
    }.toSet()

    @Test
    fun featureNamesAndServerContractAgree() {
        assertEquals(MobileFeature.entries.map { it.key }.toSet(), features)
        System.getProperty("study.serverSpec")?.let { file ->
            assertEquals(Json.parseToJsonElement(File(file).readText()), spec, "Sync the mobile contract from the server")
        }
    }

    @Test
    fun collaborationExamplesCanBeReadByTheClient() {
        fun example(path: String) = paths.getValue(path).jsonObject.getValue("get").jsonObject
            .getValue("responses").jsonObject.getValue("200").jsonObject.getValue("content").jsonObject
            .getValue("application/json").jsonObject.getValue("example").jsonObject
        val notice = Json { ignoreUnknownKeys = true }.decodeFromString<RemoteNotification>(
            example("/api/mobile/push/notifications/{id}").toString())
        val task = example("/api/studio/rooms/{code}").getValue("tasks").jsonArray.single().jsonObject
        assertEquals("TASK", notice.notiGroup)
        assertEquals(notice.targetId, task.getValue("id").jsonPrimitive.content)
        assertEquals("3", example("/api/studio/notes/{id}").getValue("version").jsonPrimitive.content)
    }

    @Test
    fun actualRequestsConsumeTheServerExamples() = runTest {
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            val operation = paths.getValue(path).jsonObject.getValue(request.method.value.lowercase()).jsonObject
            val params = operation["parameters"]?.jsonArray.orEmpty().map { it.jsonObject }
            val names = params.map { it.getValue("name").jsonPrimitive.content }
            assertTrue(names.containsAll(request.url.parameters.names()), path)
            for (param in params) {
                if (param["required"]?.jsonPrimitive?.content == "true") {
                    assertTrue(param.getValue("name").jsonPrimitive.content in request.url.parameters.names(), path)
                }
            }
            if (path == "/api/mobile/auth/me") {
                return@MockEngine respond("""{"features":${Json.encodeToString(features)}}""", headers = jsonHeaders)
            }
            val ok = operation.getValue("responses").jsonObject.getValue("200").jsonObject
            val example = ok.getValue("content").jsonObject.getValue("application/json").jsonObject.getValue("example")
            val headers = headersOf(
                HttpHeaders.ContentType to listOf("application/json"),
                *ok["headers"]?.jsonObject.orEmpty().map { (name, schema) ->
                    name to listOf(schema.jsonObject.getValue("example").jsonPrimitive.content)
                }.toTypedArray(),
            )
            respond(example.toString(), headers = headers)
        }
        engine.use {
            val api = engine.testApi()
            val receipt = api.transferReceipt("123", 10000, "456", "00000000-0000-4000-8000-000000000001")
            assertEquals(10L, receipt.result)
            val members = api.searchMembers("소연")
            assertEquals(MemberSearchHit(4, "소연", "/img/friend.png"), members.list.single())
            assertEquals(null, members.nextBeforeId)
            val profile = api.loadProfileInfo("me@example.test", true)
            assertEquals(12L, profile.followers)
            assertFalse(profile.canTransfer)
            assertEquals(7, api.loadRooftopCount())
            val card = api.loadBoardMatches("검색", true, BoardSearchGroup.REPLY, 1)!!.single()
            assertEquals(42L, card.hits.single().boardId)
            assertTrue(card.hasNext)
            val rooms = api.adminRoomPage("", 0)
            assertEquals(listOf("new", "old"), rooms.rows.map { it.roomId })
            assertTrue(rooms.hasNext)
            val hits = api.searchChat("joined", "검색", "", "")
            assertEquals("m1", hits.hits.single().id)
            assertTrue(hits.hasNext)
        }
    }
}
