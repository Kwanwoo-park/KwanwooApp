package com.kwanwoo.app.feature.account

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteAccount
import com.kwanwoo.app.data.ResultResponse
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal enum class AccountKind(val label: String) {
    DEPOSIT_WITHDRAWAL("입출금"), INSTALLMENT_SAVINGS("적금"), TIME_DEPOSIT("예금"),
}

@Serializable
internal data class AccountDraft(
    val accountType: AccountKind,
    @SerialName("savingsSourceAccount") val savingsSource: String? = null,
    val monthlySavingsAmount: Long? = null,
    val monthlySavingsDay: Int? = null,
    @SerialName("autoTerminationAcknowledged") val acceptsAutoClose: Boolean? = null,
    @SerialName("timeDepositSourceAccount") val timeDepositSource: String? = null,
    val timeDepositAmount: Long? = null,
    val maturityMonths: Int? = null,
)

@Serializable
internal data class AccountSettlement(
    val terminatedAccount: String,
    val settlementAccount: String,
    val principal: Long,
    val interest: Long,
    val settlementAmount: Long,
    val matured: Boolean,
)

@Serializable
private data class SettlementResponse(val settlement: AccountSettlement)

@Serializable
private data class AccountTransfer(val account: String, val amount: Long, val tranAccount: String?, val operationKey: String)

@Serializable
private data class AccountName(val account: String, val name: String)

@Serializable
private data class SettlementRequest(val settlementAccount: String)

internal suspend fun KwanwooApi.createAccount(draft: AccountDraft): ResultResponse =
    authorizedPost("/api/account/create", draft).body<ResultResponse>().requireSuccess()

internal suspend fun KwanwooApi.moveAccountFunds(account: String, amount: Long, destination: String?, operationKey: String): ResultResponse =
    authorizedRequest(if (destination == null) "/api/account/deposit" else "/api/account/tran", HttpMethod.Patch) {
        setBody(AccountTransfer(account, amount, destination, operationKey))
    }.body<ResultResponse>().requireSuccess()

internal suspend fun KwanwooApi.renameAccount(account: String, name: String): ResultResponse =
    authorizedRequest("/api/account/change/name", HttpMethod.Patch) {
        setBody(AccountName(account, name))
    }.body<ResultResponse>().requireSuccess()

internal suspend fun KwanwooApi.removeAccount(account: String): ResultResponse =
    authorizedRequest("/api/account/delete", HttpMethod.Delete) {
        parameter("account", account)
    }.body<ResultResponse>().requireSuccess()

internal suspend fun KwanwooApi.previewSettlement(account: String, destination: String): AccountSettlement =
    authorizedRequest("/api/account/$account/termination-preview") {
        parameter("settlementAccount", destination)
    }.body<SettlementResponse>().settlement

internal suspend fun KwanwooApi.terminateAccount(account: String, destination: String): AccountSettlement =
    authorizedPost("/api/account/$account/terminate", SettlementRequest(destination)).body<SettlementResponse>().settlement

internal suspend fun KwanwooApi.cancelTransaction(id: Long): ResultResponse =
    authorizedRequest("/api/account/transactions/$id/cancel", HttpMethod.Patch).body<ResultResponse>().requireSuccess()

private fun ResultResponse.requireSuccess(): ResultResponse {
    if (result <= 0) throw ApiException(message ?: "계좌 요청을 완료하지 못했습니다")
    return this
}

internal fun RemoteAccount.interestDetails(): List<String> = buildList {
    if (accountType == "DEPOSIT_WITHDRAWAL") return@buildList
    add("연 $annualRatePercent%")
    maturityAt?.let { add("만기 ${it.take(10)}") }
    estimatedInterest?.let {
        val label = if (accountStatus == "TERMINATED") "지급 이자" else "예상 이자"
        add("$label ${it.groupedDigits()}원")
    }
    if (accountType == "INSTALLMENT_SAVINGS") {
        monthlySavingsDay?.let { day ->
            val amountLabel = monthlySavingsAmount?.let { " ${it.groupedDigits()}원" }.orEmpty()
            add("매월 ${day}일 자동이체$amountLabel")
        }
        savingsSource?.let { add("자동이체 출금 계좌 $it") }
        nextPaymentDate?.let { add("다음 납입일 $it") }
    }
    maturityMonths?.takeIf { accountType == "TIME_DEPOSIT" }?.let { add("약정 기간 ${it}개월") }
}
