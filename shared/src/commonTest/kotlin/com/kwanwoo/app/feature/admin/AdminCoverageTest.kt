package com.kwanwoo.app.feature.admin

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.studyFeature
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.feature.studio.AuditFilter
import com.kwanwoo.app.feature.studio.callSummary
import com.kwanwoo.app.feature.studio.matchingRoutes
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class AdminCoverageTest {
    @Test
    fun liveSamplesRollOffAndRestartWithoutJoiningUnrelatedMeasurements() {
        fun response(time: Long, since: Long?, vararg times: Long) = buildJsonObject {
            put("sampledAt", time)
            if (since != null) put("since", since)
            putJsonArray("recentHistory") { times.forEach { addJsonObject { put("sampledAt", it) } } }
        }
        val first = response(61000L, null, 1000, 2000, 61000)
        val next = mergeReadings(first, response(62000L, 61000, 62000))
        assertEquals(listOf(2000L, 61000L, 62000L), next.list("recentHistory").map { it.num("sampledAt") })
        val restarted = response(63000L, null, 63000)
        assertEquals(restarted, mergeReadings(next, restarted))
    }

    @Test
    fun adminQueriesKeepTheCursorScopedToTheSelectedFilters() {
        val audit = AuditFilter(30, "failed", "37", "/posts")
        assertNull(audit.error)
        assertTrue(audit.request("time|1").contains("days=30&result=failed&actor=37&path=%2Fposts&cursor=time%7C1"))
        assertNotNull(audit.copy(actor = "9223372036854775808").error)
        assertNotNull(audit.copy(path = "/posts?private").error)
        fun route(path: String, failed: Int, average: Double) = buildJsonObject {
            put("route", path)
            put("failed", failed)
            put("averageMs", average)
        }
        val slow = route("GET /posts", 1, 34.8)
        val fast = route("GET /memos", 2, 34.4)
        val routes = listOf(fast, slow, route("POST /memos", 1, 45.0), route("GET /events", 0, 38.0))
        assertEquals(listOf(slow, fast), matchingRoutes(routes, "get", "failed", "averageMs"))
    }

    @Test
    fun previousBlocksStayOutOfActiveRowsAndOnlyPendingWordsCanBeSelected() {
        val page = AdminPage(Json.parseToJsonElement("""{"previousBlocks":[{"ipAddress":"192.0.2.1"}],"list":[]}""").jsonObject, null)
        assertTrue(page.summary.isEmpty() && page.rows.isEmpty())
        assertEquals(1, page.data.list("previousBlocks").size)
        fun word(state: String) = buildJsonObject { put("id", 1L); put("status", state) }
        assertTrue(word("PROPOSAL").selectableWord())
        assertTrue(word("EXAMINE").selectableWord())
        assertFalse(word("APPROVAL").selectableWord())
    }

    @Test
    fun securityLinksRequireAdminAndUseReadOnlyRoutes() {
        for ((link, section) in mapOf("/admin/recovery-codes" to Section.RECOVERY, "/admin/login-security" to Section.LOGIN_STATS)) {
            assertNull(studyFeature(link, false))
            val page = assertIs<FeatureRoute.Admin>(studyFeature(link, true)).query
            assertEquals(section, page.section)
            assertEquals(if (section == Section.LOGIN_STATS) mapOf("native" to "1") else emptyMap(), page.params())
        }
    }

    @Test
    fun boardListingUsesOnlyTheAdminTableAndKeepsPagination() = runTest {
        val page = """
            <a href="/board/view?id=4">unrelated</a>
            <tbody id="tbody">
              <tr>
                <td><a href="./view?id=8000000021"><span>25</span></a></td>
                <td><a href="/member/search/detail?email=abc%2Btest%40example.test"><span>Kim &amp; Lee</span></a></td>
                <td><span>2026-12-19</span></td>
              </tr>
            </tbody>
            <a class="page-link" href="/board/all?page=1&amp;size=20"><span>2</span></a>
        """.trimIndent()
        assertNull(studyFeature("/board/all", false))
        val admin = assertIs<FeatureRoute.Admin>(studyFeature("/board/all", true))
        assertEquals(Section.ALL_POSTS, admin.query.section)
        MockEngine { req ->
            when (req.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"id":8,"role":"ADMIN"}""", headers = jsonHeaders)
                "/board/all" -> {
                    assertEquals("0", req.url.parameters["page"])
                    assertEquals("20", req.url.parameters["size"])
                    respond(page, headers = headersOf(HttpHeaders.ContentType, "text/html"))
                }
                else -> error("Unexpected route")
            }
        }.use { engine ->
            val result = engine.testApi().adminPage(admin.query)
            assertEquals("1", result.next(0))
            val post = result.rows.single()
            assertEquals(8000000021L, post.num("id"))
            assertEquals("abc+test@example.test", post.str("email"))
            assertEquals("Kim & Lee", post.str("memberName"))
            assertEquals("2026-12-19", post.str("registerTime"))
        }
        assertNull(parseAdminBoards(page, 1).next(1))
        assertTrue(parseAdminBoards("""<tbody id="tbody"></tbody>""", 0).rows.isEmpty())
        assertFailsWith<ApiException> { parseAdminBoards("<html>접근 차단</html>", 0) }
        assertFailsWith<ApiException> { parseAdminBoards(page.replace("./view", "https://other.invalid/view"), 0) }
    }

    @Test
    fun revokedAdminDoesNotRequestLegacyBoardTable() = runTest {
        MockEngine { req ->
            assertEquals("/api/mobile/auth/me", req.url.encodedPath)
            respond("""{"id":1,"role":"USER"}""", headers = jsonHeaders)
        }.use { engine ->
            val denied = assertFailsWith<ApiException> { engine.testApi().adminBoards(0) }
            assertEquals(403, denied.statusCode)
        }
    }

    @Test
    fun adminStatsHandleUnmeasuredQualityAndDifferentColumnCasing() {
        fun lines(json: String) = Json.parseToJsonElement(json).jsonObject.callSummary()
        assertEquals(listOf("종료 · 참여 4건", "복구 3회 · 이어받기 1회", "평균 왕복 42ms · 손실 1.3%"),
            lines("""{"outcome":"ENDED","participants":4,"recoveries":3,"transfers":1,"mean_rtt":41.8,"mean_loss":1.31}"""))
        assertEquals("품질 미측정", lines("""{"outcome":"MISSED","mean_rtt":null,"mean_loss":null}""").last())
        assertEquals("평균 왕복 53ms", lines("""{"MEAN_RTT":53,"MEAN_LOSS":null}""").last())
    }
}
