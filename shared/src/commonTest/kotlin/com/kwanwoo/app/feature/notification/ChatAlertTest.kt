package com.kwanwoo.app.feature.notification

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.*
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlin.uuid.Uuid
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class ChatAlertTest {
    private val chat = RemoteNotification(78, "새 메시지", notiGroup = "CHAT", url = "room-2", targetId = "m-1")

    @Test fun onlyUnreadChatActionsAcceptRawRoomIdentifiers() {
        assertEquals("room-2", chat.actionableRoom)
        assertNull(chat.copy(readStatus = "READ").actionableRoom)
        assertNull(chat.copy(notiGroup = "CALL").actionableRoom)
        assertNull(chat.copy(notiGroup = "MEETING").actionableRoom)
        assertNull(chat.copy(url = "https://other.invalid/room").actionableRoom)
        assertNull(chat.copy(url = "../other").actionableRoom)
        assertNull(chat.copy(id = 0).actionableRoom)
        assertNull(chat.copy(targetId = null).actionableRoom)
    }

    @Test fun readAndReplyUseTheAlertTransactionAndRejectStaleNotifications() = runTest {
        val actions = mutableListOf<JsonObject>()
        val key = Uuid.random()
        MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/chat/rooms/room-2/alert", request.url.encodedPath)
            actions += Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            if (actions.size == 3) respond("""{"message":"이미 확인한 알림입니다."}""", HttpStatusCode.Conflict, jsonHeaders)
            else respond("", HttpStatusCode.NoContent)
        }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<IllegalArgumentException> { api.handleChatAlert(chat, "  ", key) }
            assertFailsWith<IllegalArgumentException> { api.handleChatAlert(chat, "x".repeat(256), key) }
            assertFailsWith<IllegalArgumentException> { api.handleChatAlert(chat, "답장") }
            api.handleChatAlert(chat)
            api.handleChatAlert(chat, " 답장 ", key)
            assertEquals("KW_READ", actions[0]["action"]?.jsonPrimitive?.content)
            assertEquals("KW_REPLY", actions[1]["action"]?.jsonPrimitive?.content)
            assertEquals(key.toString(), actions[1]["key"]?.jsonPrimitive?.content)
            assertEquals("답장", actions[1]["text"]?.jsonPrimitive?.content)
            assertTrue(actions.all { it["notification"]?.jsonPrimitive?.long == 78L && it["through"]?.jsonPrimitive?.content == "m-1" })
            val stale = assertFailsWith<ApiException> { api.handleChatAlert(chat, "답장", key) }
            assertEquals(409, stale.statusCode)
            assertEquals(3, actions.size)
        }
    }
}
