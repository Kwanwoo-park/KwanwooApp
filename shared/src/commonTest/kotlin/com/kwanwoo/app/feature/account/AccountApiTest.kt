package com.kwanwoo.app.feature.account

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.studyHost
import com.kwanwoo.app.data.AuthTokens
import com.kwanwoo.app.data.MemoryTokens
import com.kwanwoo.app.data.RemoteAccount
import com.kwanwoo.app.data.TransferRecipient
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.loadRecipients
import com.kwanwoo.app.data.parseRecipients
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.ui.model.toUiAccount
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement

class AccountApiTest {
    @Test
    fun receiptLookupNeverFallsBackToTransferOnLegacyServers() = runTest {
        var saved: String? = null
        val moves = PendingMoves({ saved }) { saved = it; true }
        var key = ""
        assertFailsWith<IllegalStateException> {
            moves.submit("123", 100000L, "456") { key = it; error("lost response") }
        }
        var lookups = 0
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("{}", headers = jsonHeaders)
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/account/tran/receipt", request.url.encodedPath)
            assertEquals(Json.parseToJsonElement("""{"account":"123","amount":100000,"tranAccount":"456","operationKey":"$key"}"""),
                Json.parseToJsonElement(request.body.toByteArray().decodeToString()))
            lookups++
            if (lookups == 1) respond("{}", HttpStatusCode.NotFound, jsonHeaders)
            else respond("""{"result":10}""", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            suspend fun lookup() = moves.submit("123", 100000L, "456", receiptOnly = true) {
                api.transferReceipt("123", 100000L, "456", it)
            }
            assertEquals(404, assertFailsWith<ApiException> { lookup() }.statusCode)
            assertEquals(10L, lookup().result)
            assertFailsWith<ApiException> { lookup() }
            assertEquals(2, lookups)
        }
    }

    @Test
    fun approvalStopsIfLoginChangesBeforeConfirmation() = runTest {
        var attempts = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/logout", "/api/mobile/auth/me" -> respond("{}", headers = jsonHeaders)
                else -> {
                    attempts++
                    respond("""{"code":"PAYMENT_APPROVAL","message":"승인 요청"}""",
                        HttpStatusCode.fromValue(428), jsonHeaders)
                }
            }
        }.use { engine ->
            // No refresh token, so logout changes the session synchronously without a network wait.
            val tokens = MemoryTokens(refresh = null)
            val api = engine.testApi(tokens)
            val result = async { runCatching { api.moveAccountFunds("123", 100000L, "456", "same-key") } }
            val prompt = api.paymentPrompt.first { it != null }!!
            api.logout()
            tokens.save(AuthTokens("other", "other-refresh"))
            prompt.answer.complete("123456")
            assertEquals("로그인 세션이 변경되었습니다", result.await().exceptionOrNull()?.message)
            assertEquals(1, attempts)
        }
    }

    @Test
    fun emailApprovalResubmitsTheSameTransferOnlyAfterConfirmation() = runTest {
        val bodies = mutableListOf<String>()
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("{}", headers = jsonHeaders)
            assertEquals("/api/account/tran", request.url.encodedPath)
            bodies += request.body.toByteArray().decodeToString()
            val code = request.headers["X-Study-Payment-Code"]
            if (bodies.size == 1) {
                assertEquals(null, code)
                respond("""{"result":-428,"code":"PAYMENT_APPROVAL","message":"승인 요청"}""",
                    HttpStatusCode.fromValue(428), jsonHeaders)
            } else {
                assertEquals("012345", code)
                assertEquals("Bearer renewed", request.headers[HttpHeaders.Authorization])
                respond("""{"result":10}""", headers = jsonHeaders)
            }
        }.use { engine ->
            val tokens = MemoryTokens()
            val api = engine.testApi(tokens)
            val transfer = async { api.moveAccountFunds("123", 100000L, "456", "same-key") }
            val prompt = api.paymentPrompt.first { it != null }!!
            assertEquals("승인 요청", prompt.message)
            assertEquals(1, bodies.size)
            tokens.save(AuthTokens("renewed", "rotated"))
            prompt.answer.complete("012345")
            assertEquals(10L, transfer.await().result)
            assertEquals(null, api.paymentPrompt.value)
            assertEquals(2, bodies.size)
            assertEquals(bodies.first(), bodies.last())
        }
    }

    @Test
    fun accountLabelsAndPermissionsWorkWithBothResponseFormats() = runTest {
        MockEngine { request ->
            assertEquals("/api/account/list", request.url.encodedPath)
            respond("""{"result":10,"list":[
                {"account":"1","accountType":"DEPOSIT_WITHDRAWAL","accountTypeName":"보통예금","outgoingTransferAllowed":false},
                {"account":"2","accountType":"INSTALLMENT_SAVINGS","depositAllowed":false},
                {"account":"3","accountType":"TIME_DEPOSIT","accountTypeName":null},
                {"account":"4","accountType":"DEPOSIT_WITHDRAWAL"},
                {"account":"5","accountType":"INSTALLMENT_SAVINGS","accountStatus":"TERMINATED","depositAllowed":true}
            ]}""", headers = jsonHeaders)
        }.use { engine ->
            val accounts = engine.testApi().loadAccounts().list
            assertEquals(listOf("보통예금", "적금", "예금", "입출금", "적금"), accounts.map { it.toUiAccount().type })
            assertEquals(listOf("1", "4"), accounts.filter { it.isActiveChecking }.map { it.account })
            assertEquals(listOf("4"), accounts.filter { it.canTransfer }.map { it.account })
            assertEquals(listOf("1", "4"), accounts.filter { it.canDeposit }.map { it.account })
        }
    }

    @Test
    fun checkingActionsRespectBalanceAndPermissions() {
        val checking = RemoteAccount(account = "001", amount = 10_000)
        assertEquals(
            listOf(AccountAction.RENAME, AccountAction.TRANSFER, AccountAction.DEPOSIT),
            checking.managementActions(),
        )
        val restricted = checking.copy(amount = 0, outgoingTransferAllowed = false, depositAllowed = false)
        assertEquals(listOf(AccountAction.RENAME, AccountAction.DELETE), restricted.managementActions())
    }

    @Test
    fun depositActionsFollowMaturityAndClosure() {
        val deposit = RemoteAccount(account = "002", accountType = "TIME_DEPOSIT", amount = 10_000)
        val matured = deposit.copy(accountStatus = "MATURED", depositAllowed = true)
        val closed = deposit.copy(accountStatus = "TERMINATED")
        val openActions = listOf(AccountAction.RENAME, AccountAction.TERMINATE)
        assertEquals(openActions, deposit.managementActions())
        assertEquals(openActions, matured.managementActions())
        assertEquals(listOf(AccountAction.RENAME), closed.managementActions())
        assertEquals(listOf(AccountAction.RENAME, AccountAction.DELETE), closed.copy(amount = 0).managementActions())
    }

    @Test
    fun transferParsesAccountChoices() {
        val html = """
            <p class="account-page-description">이체할 상대 계좌를 선택해주세요</p>
            <form class="account-page-row" method="get" action="/account">
                <input type="hidden" name="tranName" value="김가람">
                <input type="hidden" name="tranAccount" value="0123456789">
                <div class="account-page-name">생활 &amp; 기록</div>
                <div class="account-type-badge">입출금</div>
            </form>
        """.trimIndent()
        assertEquals(TransferRecipient("0123456789", "생활 & 기록", "입출금"), parseRecipients(html).single())
    }

    @Test
    fun transferParsesRedirectWithoutHttp() = runTest {
        var requests = 0
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("{}", headers = jsonHeaders)
            requests++
            assertEquals("https", request.url.protocol.name)
            assertEquals("/account/transfer", request.url.encodedPath)
            assertEquals("example@example.invalid", request.url.parameters["email"])
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond("", HttpStatusCode.Found, headersOf(
                HttpHeaders.Location, "http://$studyHost/account?tranAccount=0123456789&tranName=%EA%B0%80%EB%9E%8C",
            ))
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(TransferRecipient("0123456789", "가람", ""), api.loadRecipients("example@example.invalid").single())
        }
        assertEquals(1, requests)
    }

    @Test
    fun accountFieldsMatchServerJson() {
        val savings = AccountDraft(AccountKind.INSTALLMENT_SAVINGS, savingsSource = "001", acceptsAutoClose = true)
        val deposit = AccountDraft(AccountKind.TIME_DEPOSIT, timeDepositSource = "002")
        assertEquals(
            Json.parseToJsonElement("""{"accountType":"INSTALLMENT_SAVINGS","savingsSourceAccount":"001","autoTerminationAcknowledged":true}"""),
            Json.encodeToJsonElement(savings),
        )
        assertEquals(
            Json.parseToJsonElement("""{"accountType":"TIME_DEPOSIT","timeDepositSourceAccount":"002"}"""),
            Json.encodeToJsonElement(deposit),
        )

        val account = Json.decodeFromString<RemoteAccount>(
            """{"account":"003","annualInterestRatePercent":3.25,"savingsSourceAccount":"001","nextSavingsPaymentDate":"2027-01-15"}""",
        )
        assertEquals(3.25, account.annualRatePercent)
        assertEquals("001", account.savingsSource)
        assertEquals("2027-01-15", account.nextPaymentDate)
    }

    @Test
    fun settlementPreviewKeepsExactAmounts() = runTest {
        val requests = mutableListOf<HttpMethod>()
        val payload = """{"result":10,"settlement":{"terminatedAccount":"123","settlementAccount":"456","principal":9007199254740993,"interest":2,"settlementAmount":9007199254740995,"matured":true}}"""
        MockEngine { request ->
            requests.add(request.method)
            when (request.url.encodedPath) {
                "/api/account/123/termination-preview" -> assertEquals("456", request.url.parameters["settlementAccount"])
                "/api/account/123/terminate" -> assertEquals("""{"settlementAccount":"456"}""", request.body.toByteArray().decodeToString())
                else -> error("Unexpected settlement request")
            }
            respond(payload, headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val estimate = api.previewSettlement("123", "456")
            assertEquals(9_007_199_254_740_995L, estimate.settlementAmount)
            assertEquals(listOf(HttpMethod.Get), requests)
            assertEquals(estimate, api.terminateAccount("123", "456"))
        }
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), requests)
    }
}
