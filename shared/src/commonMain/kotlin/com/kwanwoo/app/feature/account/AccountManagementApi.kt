package com.kwanwoo.app.feature.account

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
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

internal suspend fun KwanwooApi.transferReceipt(
    account: String, amount: Long, destination: String, operationKey: String,
): ResultResponse = try {
    // Keep this separate from /tran. An older server can ignore extra request fields.
    authorizedPost("/api/account/tran/receipt", AccountTransfer(account, amount, destination, operationKey))
        .body<ResultResponse>().requireSuccess()
} catch (error: ApiException) {
    if (error.statusCode != 404 && error.statusCode != 405) throw error
    throw ApiException("이체 결과를 조회할 수 없습니다. 새 이체를 실행하지 않았습니다. 거래 내역을 확인해 주세요.", error.statusCode)
}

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
