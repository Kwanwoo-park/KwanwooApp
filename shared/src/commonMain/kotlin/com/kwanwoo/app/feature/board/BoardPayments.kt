package com.kwanwoo.app.feature.board

import com.kwanwoo.app.core.network.*
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable

private const val PURCHASE = "/api/board/purchase"
private val accountNumber = Regex("[0-9]{1,32}")

@Serializable
internal data class SaleTerms(val price: String = "", val preview: String = "") {
    fun valid() = price.toLongOrNull() in 1L..1_000_000L && preview.trim().length in 1..80
}

internal class PayoutSelection(val account: String) {
    val revision = kotlin.uuid.Uuid.random().toString()
}

internal class BoardSale(val terms: SaleTerms, private val payout: String) {
    init { require(terms.valid() && accountNumber.matches(payout)) }

    fun fields() = mapOf(
        "price" to terms.price.toLong().toString(),
        "preview" to terms.preview.trim(),
        "payoutAccount" to payout,
    )
}

@Serializable
internal class PurchaseAccount(val account: String, val name: String, val amount: Long)

@Serializable
private class PurchaseOptions(val accounts: List<PurchaseAccount>, val token: String)

internal class Checkout(val accounts: List<PurchaseAccount>, val token: ActionToken)

@Serializable
private class PurchaseRequest(val boardId: Long, val account: String, val expectedPrice: Long)

@Serializable
internal class Receipt(val result: Int, val transactionId: Long, val alreadyPurchased: Boolean)

internal suspend fun KwanwooApi.checkout(): Checkout {
    val response = authorizedGet(PURCHASE)
    val options = response.body<PurchaseOptions>()
    return Checkout(options.accounts.filter { accountNumber.matches(it.account) },
        response.actionToken("BOARD-PAYMENT-CSRF", options.token))
}

internal suspend fun KwanwooApi.purchaseBoard(
    checkout: Checkout, boardId: Long, account: String, expectedPrice: Long,
): Receipt {
    require(boardId > 0 && expectedPrice in 1L..1_000_000L)
    require(checkout.accounts.any { it.account == account && it.amount >= expectedPrice })
    val receipt = authorizedRequest(PURCHASE, HttpMethod.Post) {
        checkout.token.applyTo(this)
        setBody(PurchaseRequest(boardId, account, expectedPrice))
    }.body<Receipt>()
    if (receipt.result != 10 || receipt.transactionId <= 0) throw ApiException("구매 결과를 확인해 주세요.")
    return receipt
}

internal data class PurchasedPost(val id: Long, val info: String, val preview: String, val amount: String)
internal class PurchasePage(val posts: List<PurchasedPost>, val hasNext: Boolean)

private val purchasedItem = Regex("""<a\b[^>]*href="/board/view\?id=(\d+)"[^>]*>(.*?)</a>""", htmlOptions)
private val purchaseInfo = Regex("""<span\b[^>]*class="small"[^>]*>(.*?)</span>""", htmlOptions)
private val purchaseIntro = Regex("""<strong\b[^>]*>(.*?)</strong>""", htmlOptions)
private val purchaseAmount = Regex("""<span\b[^>]*class="post-price"[^>]*>([\d,]+원)""", htmlOptions)

internal fun purchasedPage(html: String, page: Int): PurchasePage {
    val posts = purchasedItem.findAll(html).mapNotNull {
        val row = it.groupValues[2]
        val id = it.groupValues[1].toLongOrNull()?.takeIf { value -> value > 0 } ?: return@mapNotNull null
        val amount = purchaseAmount.textFrom(row).ifEmpty { return@mapNotNull null }
        PurchasedPost(id, purchaseInfo.textFrom(row), purchaseIntro.textFrom(row), amount)
    }.toList()
    if (posts.isEmpty() && "표시할 구매 기록이 없어요." !in html) throw ApiException("구매한 글 목록을 확인할 수 없습니다.")
    return PurchasePage(posts, """href="/board/purchases?page=${page + 1}"""" in html)
}

internal suspend fun KwanwooApi.purchasedBoards(page: Int): PurchasePage =
    purchasedPage(loadMemberPage("/board/purchases") { parameter("page", page) }.bodyAsText(), page)
