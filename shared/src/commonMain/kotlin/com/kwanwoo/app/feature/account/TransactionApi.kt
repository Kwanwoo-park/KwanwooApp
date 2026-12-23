package com.kwanwoo.app.feature.account

import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import kotlinx.serialization.Serializable

@Serializable
internal data class RemoteTransaction(
    val id: Long,
    val transactionType: String,
    val transactionStatus: String,
    val amount: Long,
    val fee: Long = 0,
    val withdrawalAccount: String? = null,
    val depositAccount: String? = null,
    val memo: String? = null,
    val counterpartyName: String? = null,
    val transactionTime: String = "",
    val cancelable: Boolean = false,
    val paymentPurpose: String? = null,
)

@Serializable
internal data class TransactionPage(
    val list: List<RemoteTransaction>, val page: Int, val totalPages: Int, val hasNext: Boolean, val hasPrevious: Boolean,
)

internal suspend fun KwanwooApi.loadTransactions(account: String, page: Int): TransactionPage =
    authorizedRequest("/api/account/transactions") {
        parameter("account", account)
        parameter("page", page)
    }.body()

internal fun Long.groupedDigits(): String {
    val text = toString()
    val digits = text.removePrefix("-").reversed().chunked(3).joinToString(",").reversed()
    return if (text.startsWith('-')) "-$digits" else digits
}
