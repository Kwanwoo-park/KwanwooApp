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
    data object Sent : PaymentPage("보낸 후원")
}

@Serializable
private data class Entries<T>(val items: List<T>, val more: Boolean)

@Serializable
private data class SupportEntry(val name: String?, val amount: Long, val message: String, val at: String)

@Composable
internal fun PaymentsScreen(
    api: KwanwooApi, owner: Long, page: PaymentPage, back: () -> Unit, unauthorized: () -> Unit,
    open: (PaymentPage) -> Unit, replace: (PaymentPage) -> Unit, manage: () -> Unit, changed: () -> Unit,
) {
    val panel = rememberPanel(api, unauthorized)
    FeaturePage(page.title, back, trailing = {
        TextButton(onClick = panel::reload) { Text("새로고침") }
    }) {
        val tabs = listOf(PaymentPage.Received, PaymentPage.Sent, PaymentPage.Settings)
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
