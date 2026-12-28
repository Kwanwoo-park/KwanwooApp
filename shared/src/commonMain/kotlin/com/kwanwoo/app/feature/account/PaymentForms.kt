package com.kwanwoo.app.feature.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureChoice
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.feature.board.PurchaseAccount
import com.kwanwoo.app.ui.RemotePanel

private const val UNKNOWN = "결과를 확인하지 못했어요. 내역을 먼저 확인해 주세요. 같은 내용으로 다시 요청하면 중복 처리되지 않아요."

@Composable
private fun PaymentButton(
    label: String, summary: String, enabled: Boolean, unauthorized: () -> Unit, panel: RemotePanel,
    changed: () -> Unit = {}, next: (() -> Unit)? = null, action: suspend () -> String,
) {
    var confirming by remember { mutableStateOf(false) }
    var response by remember { mutableStateOf<String?>(null) }
    Button(enabled = enabled && response == null, onClick = { confirming = true }) { Text(label) }
    if (confirming) ConfirmAction(
        label, summary, "확인", { confirming = false }, unauthorized,
        action = { response = action() },
        onSuccess = {
            confirming = false
            panel.message = response.orEmpty()
            changed()
            if (next != null) next() else panel.reload()
        },
        onUnconfirmed = {
            confirming = false
            panel.message = UNKNOWN
            changed()
            panel.reload()
        },
    )
}

@Composable
private fun PaymentSession.AccountPicker(
    label: String, manage: () -> Unit, initial: String? = null,
    content: @Composable (PurchaseAccount) -> Unit,
) {
    var chosen by remember(this) { mutableStateOf(accounts.firstOrNull { it.account == initial } ?: accounts.singleOrNull()) }
    if (accounts.isEmpty()) {
        Text("입출금 계좌가 필요합니다.")
        OutlinedButton(onClick = manage) { Text("계좌 관리") }
        return
    }
    FeatureChoice(label, accounts, { "${it.name} · ${it.account} · ${it.amount.groupedDigits()}원" }) { chosen = it }
    chosen?.let { account ->
        Text("${account.name} · ${account.account}\n잔액 ${account.amount.groupedDigits()}원")
        key(account.account) { content(account) }
    }
}

@Composable
internal fun PaymentSettings(
    api: KwanwooApi, panel: RemotePanel, session: PaymentSession, unauthorized: () -> Unit, manage: () -> Unit,
) {
    val current = session.supportAccount
    Text(if (current == null) "후원받기 꺼짐" else "후원받는 계좌 · $current", style = MaterialTheme.typography.titleMedium)
    Text("프로필과 게시글에 후원 버튼을 표시합니다. 내 계좌번호는 후원자에게 공개되지 않습니다.")
    session.AccountPicker("후원받을 계좌 선택", manage, current) { selected ->
        PaymentButton(if (current == null) "후원받기 켜기" else "후원 계좌 변경", "후원 입금 계좌\n${selected.account}",
            selected.account != current, unauthorized, panel) {
            api.configureSupport(session, selected.account)
            "후원 계좌를 저장했습니다."
        }
    }
    if (current != null) PaymentButton("후원받기 끄기", "새 후원을 받지 않도록 설정합니다.", true, unauthorized, panel) {
        api.configureSupport(session, null)
        "후원받기를 껐습니다."
    }
}

@Composable
private fun AmountField(text: String, label: String, digits: Int, change: (String) -> Unit) {
    FeatureField(text, { if (it.all { c -> c in '0'..'9' }) change(it) }, label, digits,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
internal fun SupportForm(
    api: KwanwooApi, panel: RemotePanel, page: PaymentPage.Send, owner: Long,
    unauthorized: () -> Unit, manage: () -> Unit, changed: () -> Unit, sent: () -> Unit,
) {
    val moves = rememberMoves(owner)
    var input by remember { mutableStateOf("1000") }
    var note by remember { mutableStateOf("") }
    panel.Load(page, { supportAuthor(page) to paymentSession() }) { (author, session) ->
        val name = author.name ?: "회원"
        Text("${name}님에게 후원", style = MaterialTheme.typography.titleLarge)
        AmountField(input, "후원 금액 · 1~1,000,000원", 7) { input = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(100L, 500L, 1000L).forEach { value ->
                FilterChip(input == value.toString(), { input = value.toString() }, { Text("${value.groupedDigits()}원") })
            }
        }
        FeatureField(note, { note = it }, "응원 메시지 (선택, 최대 80자)", 80)
        Text("메시지는 두 사람의 후원 내역에만 남습니다.", style = MaterialTheme.typography.bodySmall)
        val amount = input.toLongOrNull() ?: 0
        session.AccountPicker("출금 계좌 선택", manage) { account ->
            val retry = moves.pending(account.account, amount, page.reference(note))
            if (retry) Text("처리 결과를 확인하지 못한 후원입니다. 같은 요청 번호로 다시 확인합니다.")
            else BalanceAfter(account, amount)
            PaymentButton("후원하기", "${name}님에게 ${amount.groupedDigits()}원\n출금 ${account.account}\n보낸 후원은 취소할 수 없습니다.",
                amount in 1..1_000_000L && (retry || account.amount >= amount), unauthorized, panel, changed, sent) {
                api.sendSupport(session, moves, page, account.account, amount, note)
                "후원 내역을 확인해 주세요."
            }
        }
    }
}

@Composable
private fun BalanceAfter(account: PurchaseAccount, amount: Long) {
    if (amount <= 0L) return
    val remaining = account.amount - amount
    if (remaining < 0) Text("${(-remaining).groupedDigits()}원 부족", color = MaterialTheme.colorScheme.error)
    else Text("결제 후 잔액 ${remaining.groupedDigits()}원")
}
