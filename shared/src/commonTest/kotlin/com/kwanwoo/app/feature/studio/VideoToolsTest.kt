package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.*
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlin.uuid.Uuid
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class VideoToolsTest {
    @Test fun recordsPrivateNotesAndTasksWithoutPostingAComment() = runTest {
        val received = mutableListOf<JsonObject>()
        MockEngine { req ->
            assertEquals("/api/studio/videos/27/notes", req.url.encodedPath)
            assertEquals("native", req.headers["X-Study-Client"])
            assertEquals(HttpMethod.Post, req.method)
            received += Json.parseToJsonElement(req.body.toByteArray().decodeToString()).jsonObject
            respond("", HttpStatusCode.NoContent)
        }.use { engine ->
            val api = engine.testApi()
            api.recordScene(27, 91, "  봐야 할 장면  ", false)
            api.recordScene(27, 23, "다시 보기", true)
            assertEquals(listOf(91L, 23L), received.map { it.num("at") })
            assertEquals(listOf("봐야 할 장면", "다시 보기"), received.map { it.str("body") })
            assertEquals(listOf(false, true), received.map { it.flag("task") })
            assertFailsWith<IllegalArgumentException> { api.recordScene(27, 12, "a".repeat(256), true) }
            assertFailsWith<IllegalArgumentException> { api.recordScene(27, 12, "a".repeat(8001), false) }
            assertFailsWith<IllegalArgumentException> { api.recordScene(27, 12, "   ", false) }
            assertFailsWith<IllegalArgumentException> { api.recordScene(27, -1, "memo", false) }
            assertEquals(2, received.size)
        }
    }

    @Test fun videoTimestampHonorsKnownAndUnknownLengths() {
        assertNull(videoSecond("", null))
        assertNull(videoSecond("-1", 1))
        assertEquals(0, videoSecond("0", null))
        assertEquals(121, videoSecond("121", 121))
        assertNull(videoSecond("122", 121))
        assertEquals(3599999, videoSecond("3599999", null))
        assertNull(sharedVideo("▶ 영상\n/recommendation?id=9&t=3600000"))
        assertNull(sharedVideo("▶ 영상\n/recommendation?id=0&t=22"))
    }

    @Test fun retriesReuseMessageIdPerRoomAndTimeUntilTheServerConfirms() = runTest {
        val ids = mutableListOf<String>()
        MockEngine { req ->
            assertEquals("/api/studio/videos/42/share", req.url.encodedPath)
            val payload = Json.parseToJsonElement(req.body.toByteArray().decodeToString()).jsonObject
            assertEquals("r-1", payload.str("room"))
            assertEquals(34L, payload.num("at"))
            ids += Uuid.parse(payload.str("messageId")).toString()
            if (ids.size == 1) respond("""{"message":"전송 확인 실패"}""", HttpStatusCode.ServiceUnavailable, jsonHeaders)
            else respond("""{"result":1}""", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val share = VideoShare()
            assertFailsWith<ApiException> { share.send(api, 42, 34, "r-1") }
            share.send(api, 42, 34, "r-1")
            share.send(api, 42, 34, "r-1")
            assertEquals(ids[0], ids[1])
            assertNotEquals(ids[1], ids[2])
        }
    }
}
