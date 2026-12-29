package com.kwanwoo.app.feature.account

import com.kwanwoo.app.core.network.ActionToken
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.actionToken
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.board.PurchaseAccount
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
private class PaymentOptions(val accounts: List<PurchaseAccount>, val supportAccount: String? = null, val token: String)

internal class PaymentSession(val accounts: List<PurchaseAccount>, val supportAccount: String?, val csrf: ActionToken)

@Serializable
internal class SupportAuthor(val id: Long, val name: String?)

@Serializable
internal class BillRoom(val name: String, val meeting: String? = null, val members: List<Candidate>) {
    @Serializable
    class Candidate(val id: Long, val name: String?, val attending: Boolean)
}

internal suspend fun KwanwooApi.paymentSession(): PaymentSession {
    val response = authorizedGet("/api/payments/options")
    val options = response.body<PaymentOptions>()
    return PaymentSession(options.accounts.filter { it.account.matches(Regex("[0-9]{1,32}")) }, options.supportAccount,
        response.actionToken("MEMBER-PAYMENT-CSRF", options.token))
}

internal suspend fun KwanwooApi.supportAuthor(page: PaymentPage.Send): SupportAuthor {
    val author = authorizedGet("/api/payments/author", buildMap {
        put("id", page.recipient.toString())
        page.board?.let { put("board", it.toString()) }
    }).body<SupportAuthor>()
    if (author.id != page.recipient) throw ApiException("후원 대상을 다시 확인해 주세요.")
    return author
}

internal suspend fun KwanwooApi.billRoom(page: PaymentPage.Create): BillRoom =
    authorizedGet("/api/payments/room", buildMap {
        put("room", page.room)
        page.meeting?.let { put("meeting", it.toString()) }
    }).body()

private suspend fun KwanwooApi.paymentWrite(
    session: PaymentSession, path: String, fields: JsonObject = JsonObject(emptyMap()),
): JsonObject = authorizedRequest("/api/payments/$path", HttpMethod.Post) {
    session.csrf.applyTo(this)
    setBody(fields)
}.body()

private fun JsonObject.confirmedId(field: String): Long =
    this[field]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 } ?: throw ApiException("처리 내역을 다시 확인해 주세요.")

internal suspend fun KwanwooApi.configureSupport(session: PaymentSession, account: String?) {
    require(account == null || session.accounts.any { it.account == account })
    val response = paymentWrite(session, "settings", buildJsonObject {
        put("enabled", account != null)
        if (account != null) put("account", account)
    })
    if (response["enabled"]?.jsonPrimitive?.booleanOrNull != (account != null))
        throw ApiException("후원 설정을 새로고침해 주세요.")
}

// Persist the same request key for the same operation if an approval or response was interrupted.
internal suspend fun KwanwooApi.sendSupport(
    session: PaymentSession, moves: PendingMoves, page: PaymentPage.Send, account: String, amount: Long, message: String,
) {
    require(page.recipient > 0 && amount in 1..1_000_000L && message.length <= 80)
    val debit = requireNotNull(session.accounts.singleOrNull { it.account == account })
    val reference = page.reference(message)
    require(debit.amount >= amount || moves.pending(account, amount, reference))
    moves.submit(account, amount, reference) { key ->
        paymentWrite(session, "support", buildJsonObject {
            put("recipient", page.recipient)
            page.board?.let { put("board", it) }
            put("account", account)
            put("amount", amount)
            put("message", message.trim())
            put("requestKey", key)
        }).confirmedId("transactionId")
    }
}

internal class BillShares(total: Long, count: Int) {
    val size = count + 1
    val amount = total / size
    val receivable = amount * count
    val ownShare = total - receivable
    val valid = count in 1..50 && total in size.toLong()..1_000_000L * size
}

internal class BillDraft(
    val page: PaymentPage.Create, val account: String, val title: String, val total: Long, members: Set<Long>,
) {
    val members = members.sorted()
    private val shares = BillShares(total, members.size)
    val amount get() = shares.amount
    val ownShare get() = shares.ownShare
    val valid get() = shares.valid && title.isNotBlank() && title.length <= 60

    fun fields() = buildJsonObject {
        put("room", page.room)
        page.meeting?.let { put("meeting", it) }
        put("account", account)
        put("title", title)
        put("total", total)
        putJsonArray("members") { members.forEach { add(it) } }
    }
}

internal suspend fun KwanwooApi.createSplit(session: PaymentSession, moves: PendingMoves, draft: BillDraft): Long {
    require(draft.valid && session.accounts.any { it.account == draft.account })
    val fields = draft.fields()
    return moves.submit(draft.account, draft.total, "split:$fields") { key ->
        paymentWrite(session, "splits", JsonObject(fields + ("requestKey" to JsonPrimitive(key)))).confirmedId("id")
    }
}

internal suspend fun KwanwooApi.paySplit(session: PaymentSession, bill: SplitBill, account: String) {
    require(!bill.mine && !bill.paid && !bill.closed && bill.amount in 1..1_000_000L)
    require(session.accounts.any { it.account == account && it.amount >= bill.amount })
    paymentWrite(session, "pay", buildJsonObject {
        put("bill", bill.id)
        put("account", account)
        put("expectedAmount", bill.amount)
    }).confirmedId("transactionId")
}

internal suspend fun KwanwooApi.remindSplit(session: PaymentSession, id: Long): Int =
    paymentWrite(session, "splits/$id/remind")["count"]?.jsonPrimitive?.intOrNull
        ?: throw ApiException("알림 전송 결과를 확인해 주세요.")

internal suspend fun KwanwooApi.closeSplit(session: PaymentSession, id: Long) {
    if (paymentWrite(session, "splits/$id/close")["closed"]?.jsonPrimitive?.booleanOrNull != true)
        throw ApiException("정산 상태를 다시 확인해 주세요.")
}
