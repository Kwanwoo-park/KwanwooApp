package com.kwanwoo.app.feature.account

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.ui.RemotePanel
import com.kwanwoo.app.ui.rememberPanel
import io.ktor.client.call.body
import kotlinx.serialization.Serializable

internal sealed class PaymentPage(val title: String) {
    data object Received : PaymentPage("받은 후원")
    data object Settings : PaymentPage("후원 설정")
    data class Send(val recipient: Long, val board: Long? = null) : PaymentPage("후원하기") {
        fun reference(message: String) = "support:$recipient:$board:${message.trim()}"
    }
    data class Create(val room: String, val meeting: Long? = null) : PaymentPage("정산 요청")
    data object Sent : PaymentPage("보낸 후원")
    data class Bills(val room: String? = null) : PaymentPage("더치페이")
    data class Bill(val id: Long) : PaymentPage("정산 상세")
}

@Serializable
private data class Entries<T>(val items: List<T>, val more: Boolean)

@Serializable
private data class SupportEntry(val name: String?, val amount: Long, val message: String, val at: String)

@Serializable
internal data class SplitBill(
    val id: Long, val room: String, val title: String, val owner: String?, val mine: Boolean,
    val total: Long, val headcount: Int, val amount: Long, val ownShare: Long,
    val paid: Boolean, val closed: Boolean, val createdAt: String,
    val participants: List<Participant>, val canRemind: Boolean,
) {
    @Serializable
    data class Participant(val name: String?, val paid: Boolean, val active: Boolean)

    val status: String
        get() = when {
            paid -> if (mine) "정산 완료" else "납부 완료"
            closed -> "마감"
            mine -> "받는 중"
            else -> "납부 대기"
        }
}

@Composable
internal fun PaymentsScreen(
    api: KwanwooApi, owner: Long, page: PaymentPage, back: () -> Unit, unauthorized: () -> Unit,
    open: (PaymentPage) -> Unit, replace: (PaymentPage) -> Unit, manage: () -> Unit, changed: () -> Unit,
) {
    val panel = rememberPanel(api, unauthorized)
    FeaturePage(page.title, back, trailing = {
        TextButton(onClick = panel::reload) { Text("새로고침") }
    }) {
        val tabs = listOf(PaymentPage.Received, PaymentPage.Sent, PaymentPage.Bills(), PaymentPage.Settings)
        if (page in tabs) {
            FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tabs.forEach { tab ->
                    FilterChip(tab == page, { if (page != tab) replace(tab) }, { Text(tab.title) })
                }
            }
        }
        panel.Status()
        key(page) {
            FeatureForm {
                when (page) {
                    PaymentPage.Received, PaymentPage.Sent -> panel.SupportHistory(page == PaymentPage.Received)
                    PaymentPage.Settings -> panel.Load(page, { paymentSession() }) { session ->
                        key(session) { PaymentSettings(api, panel, session, unauthorized, manage) }
                    }
                    is PaymentPage.Send -> SupportForm(api, panel, page, owner, unauthorized, manage, changed) {
                        replace(PaymentPage.Sent)
                    }
                    is PaymentPage.Create -> NewBillForm(api, panel, page, owner, unauthorized, manage) {
                        replace(PaymentPage.Bill(it))
                    }
                    is PaymentPage.Bills -> {
                        if (page.room == null) Text("채팅방이나 모임에서 정산을 시작할 수 있어요.")
                        else Button(onClick = { open(PaymentPage.Create(page.room)) }) { Text("이 방에서 정산 요청") }
                        panel.Bills(page.room, open)
                    }
                    is PaymentPage.Bill -> panel.Load(page, { authorizedGet("/api/payments/splits/${page.id}").body<SplitBill>() }) { bill ->
                        BillDetail(bill)
                        BillActions(api, panel, bill, unauthorized, manage, changed)
                        TextButton(onClick = { replace(PaymentPage.Bills(bill.room)) }) { Text("이 방의 정산 내역") }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> RemotePanel.History(
    path: String, empty: String, fetch: suspend KwanwooApi.(Int) -> Entries<T>, row: @Composable (T) -> Unit,
) {
    var page by remember(path) { mutableIntStateOf(0) }
    Load(path to page, { fetch(page) }) { result ->
        if (result.items.isEmpty()) Text(empty)
        result.items.forEach { row(it) }
        if (page > 0 || result.more) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = page > 0, onClick = { page-- }) { Text("이전") }
            TextButton(enabled = result.more, onClick = { page++ }) { Text("다음") }
        }
    }
}

@Composable
private fun RemotePanel.SupportHistory(received: Boolean) {
    History<SupportEntry>("support-$received", "후원 내역이 없습니다.", { page ->
        authorizedGet("/api/payments/support", mapOf("received" to received.toString(), "page" to page.toString())).body()
    }) { item ->
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${item.name ?: "탈퇴한 회원"} · ${item.amount.groupedDigits()}원", style = MaterialTheme.typography.titleMedium)
                if (item.message.isNotBlank()) Text(item.message)
                Text(item.at.take(16).replace('T', ' '), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun RemotePanel.Bills(room: String?, open: (PaymentPage) -> Unit) {
    History<SplitBill>("bills-$room", "참여한 정산이 없습니다.", { page ->
        authorizedGet("/api/payments/splits", buildMap {
            put("page", page.toString())
            if (room != null) put("room", room)
        }).body()
    }) { bill ->
        OutlinedCard(onClick = { open(PaymentPage.Bill(bill.id)) }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(bill.title, style = MaterialTheme.typography.titleMedium)
                Text("${bill.owner ?: "탈퇴한 회원"} · ${bill.status} · 1인 ${bill.amount.groupedDigits()}원")
                Text(bill.createdAt.take(16).replace('T', ' '), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun BillDetail(bill: SplitBill) {
    Text(bill.title, style = MaterialTheme.typography.headlineSmall)
    Text("${bill.owner ?: "탈퇴한 회원"} · ${bill.createdAt.take(16).replace('T', ' ')} · ${bill.status}")
    Text("총 ${bill.total.groupedDigits()}원 · ${bill.headcount}명")
    Text("1인 ${bill.amount.groupedDigits()}원 · 요청자 부담 ${bill.ownShare.groupedDigits()}원")
    if (bill.mine) {
        HorizontalDivider()
        for (person in bill.participants) {
            val state = when {
                person.paid -> "납부 완료"
                !person.active -> "참여 종료"
                else -> "미납"
            }
            Text("${person.name ?: "탈퇴한 회원"} · $state")
        }
    }
}
