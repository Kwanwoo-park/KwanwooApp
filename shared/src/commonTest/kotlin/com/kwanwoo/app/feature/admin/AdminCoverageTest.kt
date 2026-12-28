package com.kwanwoo.app.feature.admin

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.studyFeature
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.feature.studio.callSummary
import com.kwanwoo.app.feature.studio.num
import com.kwanwoo.app.feature.studio.str
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class AdminCoverageTest {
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
