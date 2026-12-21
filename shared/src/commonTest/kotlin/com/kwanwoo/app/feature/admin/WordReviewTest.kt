package com.kwanwoo.app.feature.admin

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.studyFeature
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.feature.member.*
import com.kwanwoo.app.feature.studio.str
import io.ktor.client.engine.mock.*
import io.ktor.http.HttpMethod
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class WordReviewTest {
    @Test fun memberSubmissionAndStatusUseTheReportService() = runTest {
        assertEquals(FeatureRoute.WordRequest, studyFeature("/forbidden/list", false))
        assertEquals(FeatureRoute.WordRequest, studyFeature("/report?targetType=FORBIDDEN_WORD", false))
        assertEquals(FeatureRoute.Reports, studyFeature("/report/my", false))
        assertNull(studyFeature("/report?targetType=MEMBER", false))
        val draft = ReportDraft(ReportTargetType.FORBIDDEN_WORD, "예시", ReportReason.ETC, "신청 사유", "상세 내용", null)
        val requests = mutableListOf<String>()
        MockEngine { req ->
            val path = req.url.encodedPath
            requests += path
            if (path == "/api/report") {
                assertEquals(HttpMethod.Post, req.method)
                val obj = Json.parseToJsonElement(req.body.toByteArray().decodeToString()).jsonObject
                assertEquals("FORBIDDEN_WORD", obj.str("targetType"))
                assertEquals("예시", obj.str("targetId"))
                assertFalse("risk" in obj)
                respond("""{"result":17}""", headers = jsonHeaders)
            } else {
                assertEquals("/api/report/my", path)
                respond("""{"page":0,"totalPages":1,"list":[{"id":17,"status":"RESOLVED","targetType":"FORBIDDEN_WORD","targetId":"예시","reason":"ETC","action":"REGISTER_WORD"}]}""", headers = jsonHeaders)
            }
        }.use { engine ->
            val api = engine.testApi()
            for (value in listOf(" ", "X\nY", "가".repeat(101))) {
                assertFailsWith<IllegalArgumentException> { api.createReport(draft.copy(targetId = value)) }
            }
            assertFailsWith<IllegalArgumentException> { api.createReport(draft.copy(reasonDetail = "")) }
            api.createReport(draft)
            val report = api.loadReports(0).list.single()
            assertEquals(ReportTargetType.FORBIDDEN_WORD, report.targetType)
            assertEquals("REGISTER_WORD", report.action)
            assertEquals(listOf("/api/report", "/api/report/my"), requests)
        }
    }

    @Test fun adminNotificationLoadsOneReportAndOnlyApprovalSendsRisk() = runTest {
        assertEquals(Section.WORDS, Section.initial("/admin/forbidden/word/apply"))
        assertNull(studyFeature("/admin/report?reportId=17", false))
        val query = AdminQuery.initial("/admin/report?reportId=17")
        assertTrue(AdminQuery.initial("/admin/report?reportId=17&reportId=18").filters.isEmpty())
        assertTrue(AdminQuery.initial("/admin/report?reportId=-1").filters.isEmpty())
        val decisions = mutableListOf<JsonObject>()
        MockEngine { req ->
            assertEquals("/api/admin/report/17", req.url.encodedPath)
            if (req.method == HttpMethod.Get) {
                respond("""{"report":{"id":17,"targetType":"FORBIDDEN_WORD","targetId":"예시","status":"PENDING"}}""", headers = jsonHeaders)
            } else {
                assertEquals(HttpMethod.Patch, req.method)
                decisions += Json.parseToJsonElement(req.body.toByteArray().decodeToString()).jsonObject
                respond("""{"result":17}""", headers = jsonHeaders)
            }
        }.use { engine ->
            val api = engine.testApi()
            val item = api.adminPage(query).rows.single()
            assertContains(adminLines(item), "신청 단어 · 예시")
            for (option in WordReview.entries) api.reviewRequestedWord(17, option, "처리")
        }
        assertEquals(listOf("REVIEWING", "REJECTED", "RESOLVED", "RESOLVED", "RESOLVED"), decisions.map { it.str("status") })
        assertEquals(listOf("LOW", "MIDDLE", "HIGH"), decisions.drop(2).map { it.str("risk") })
        assertTrue(decisions.take(2).all { it.str("action") == "NONE" && "risk" !in it })
        assertTrue(decisions.drop(2).all { it.str("action") == "REGISTER_WORD" })
        assertTrue(decisions.none { "suspendedUntil" in it })
        MockEngine { respond("""{"report":{"id":18}}""", headers = jsonHeaders) }.use { engine ->
            assertFailsWith<ApiException> { engine.testApi().adminPage(query) }
        }
    }
}
