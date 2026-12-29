package com.kwanwoo.app.feature.account

import com.kwanwoo.app.LockMode
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.guestAccessible
import com.kwanwoo.app.core.navigation.studyFeature
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.needsLock
import com.kwanwoo.app.ui.model.Screen
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class MemberPaymentsTest {
    @Test
    fun supportRequiresThePaymentCookieAndReusesTheKeyAfterAnUnconfirmedResponse() = runTest {
        val attempts = mutableListOf<JsonObject>()
        MockEngine { req ->
            if (req.url.encodedPath == "/api/payments/options") {
                respond("""{"result":10,"accounts":[{"account":"0042","name":"입출금","amount":5000}],"token":"form"}""",
                    headers = headersOf(
                        HttpHeaders.SetCookie to listOf("MEMBER-PAYMENT-CSRF=pair; Path=/api/payments; Secure"),
                        HttpHeaders.ContentType to listOf("application/json"),
                    ))
            } else {
                assertEquals("/api/payments/support", req.url.encodedPath)
                assertEquals(HttpMethod.Post, req.method)
                assertEquals("form", req.headers["X-XSRF-TOKEN"])
                assertContains(req.headers[HttpHeaders.Cookie].orEmpty(), "MEMBER-PAYMENT-CSRF=pair")
                attempts += Json.parseToJsonElement(req.body.toByteArray().decodeToString()).jsonObject
                if (attempts.size == 1) respond("처리 중", HttpStatusCode.ServiceUnavailable)
                else respond("""{"result":10,"transactionId":45,"repeated":true}""", headers = jsonHeaders)
            }
        }.use { engine ->
            var saved: String? = null
            fun moves() = PendingMoves({ saved }) { saved = it; true }
            val api = engine.testApi()
            val session = api.paymentSession()
            val page = PaymentPage.Send(7, 11)
            suspend fun send(amount: Long) = api.sendSupport(session, moves(), page, "0042", amount, "응원합니다")
            assertFailsWith<IllegalArgumentException> { send(5001) }
            assertFailsWith<ApiException> { send(5000) }
            assertTrue(moves().pending("0042", 5000, page.reference("응원합니다")))
            send(5000)
            assertEquals(2, attempts.size)
            assertEquals(7, attempts.first().getValue("recipient").jsonPrimitive.int)
            assertEquals(11, attempts.first().getValue("board").jsonPrimitive.int)
            assertNotNull(attempts.first()["requestKey"])
            assertEquals(attempts.first(), attempts.last())
            assertFalse(moves().pending("0042", 5000, page.reference("응원합니다")))
        }
    }

    @Test
    fun paymentLinksArePrivateAndTheRequesterPaysTheRemainder() {
        val route = assertIs<FeatureRoute.Payments>(studyFeature("/account/payments?room=team&meeting=3", false))
        assertFalse(route.guestAccessible())
        assertTrue(needsLock(LockMode.ACCOUNT, Screen.ChatRoom, route))
        assertNull(studyFeature("/account/payments?room=team&meeting=-1", false))
        assertNull(studyFeature("/account/payments?bill=12&bill=3", false))
        val page = assertIs<PaymentPage.Create>(route.page)
        assertEquals(3L, page.meeting)
        fun draft(total: Long) = BillDraft(page, "0042", "회의", total, setOf(10, 4))
        assertEquals(333L, draft(1001).amount)
        assertEquals(335L, draft(1001).ownShare)
        assertEquals(666L, BillShares(1001, 2).receivable)
        assertTrue(BillShares(51, 50).valid)
        assertFalse(BillShares(52, 51).valid)
        assertEquals(listOf(4L, 10L), draft(1001).members)
        assertTrue(draft(3_000_000).valid)
        assertFalse(draft(3_000_001).valid)
        assertFalse(draft(2).valid)
    }
}
