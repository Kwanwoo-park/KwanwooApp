package com.kwanwoo.app.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteAccount
import com.kwanwoo.app.data.TransferRecipient
import com.kwanwoo.app.data.loadRecipients
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.feature.member.FeatureChoice
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

private const val MINIMUM_AMOUNT = 10_000L
private const val UNCONFIRMED_CHANGE = "서버 응답을 받지 못했습니다. 잔액과 거래 내역에서 처리 결과를 확인해 주세요."
private val numberKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
private enum class AccountAction(val label: String) {
    TRANSFER("이체"), DEPOSIT("입금"), RENAME("이름 변경"), DELETE("계좌 삭제"), TERMINATE("해지"),
}

@Composable
internal fun ManageAccountsScreen(
    api: KwanwooApi, owner: Long, onBack: () -> Unit, onHistory: (RemoteAccount) -> Unit,
    onChanged: () -> Unit, onUnauthorized: () -> Unit,
) {
    var accounts by remember { mutableStateOf<List<RemoteAccount>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Pair<RemoteAccount, AccountAction>?>(null) }
    LaunchedEffect(revision) {
        error = null
        try {
            accounts = api.loadAccounts().list
        } catch (exception: Exception) {
            error = exception.requestError("계좌를 불러오지 못했습니다", onUnauthorized)
        }
    }
    val checking = accounts.orEmpty().filter { it.accountType == AccountKind.DEPOSIT_WITHDRAWAL.name && it.accountStatus == "ACTIVE" }
    fun updated(message: String) {
        creating = false
        selection = null
        notice = message
        revision++
        onChanged()
    }
    FeaturePage("계좌 관리", onBack, trailing = {
        TextButton(enabled = accounts != null, onClick = { creating = true }) { Text("계좌 개설") }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            notice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }
            if (error != null) item { FeatureError(error) { revision++ } }
            if (accounts == null && error == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (accounts?.isEmpty() == true) item { Text("등록된 계좌가 없습니다") }
            items(accounts.orEmpty(), key = { it.account }) { account ->
                val active = account.accountStatus == "ACTIVE"
                val checkingAccount = account.accountType == AccountKind.DEPOSIT_WITHDRAWAL.name
                val actions = buildList {
                    add(AccountAction.RENAME)
                    if (active && checkingAccount) add(AccountAction.TRANSFER)
                    if (active && account.accountType != AccountKind.TIME_DEPOSIT.name) add(AccountAction.DEPOSIT)
                    if ((checkingAccount || account.accountStatus == "TERMINATED") && account.amount == 0L) add(AccountAction.DELETE)
                    if (!checkingAccount && account.accountStatus in setOf("ACTIVE", "MATURED")) add(AccountAction.TERMINATE)
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(account.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text("${account.amount.groupedDigits()}원", style = MaterialTheme.typography.titleMedium)
                        }
                        Text("${account.accountTypeName} · ${account.account}")
                        account.interestDetails().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onHistory(account) }) { Text("거래 내역") }
                            FeatureChoice("관리", actions, { it.label }, true) { selection = account to it }
                        }
                    }
                }
            }
        }
    }
    if (creating) AccountCreateDialog(api, checking, { creating = false }, ::updated, onUnauthorized)
    selection?.let { (account, action) ->
        AccountActionDialog(api, owner, account, checking, action, { selection = null }, ::updated, onUnauthorized)
    }
}

@Composable
private fun AccountCreateDialog(
    api: KwanwooApi, checking: List<RemoteAccount>, onDismiss: () -> Unit,
    onSaved: (String) -> Unit, onUnauthorized: () -> Unit,
) {
    var kind by remember { mutableStateOf(AccountKind.DEPOSIT_WITHDRAWAL) }
    var source by remember { mutableStateOf(checking.singleOrNull()) }
    var amount by remember { mutableStateOf("") }
    var day by remember { mutableStateOf("") }
    var months by remember { mutableStateOf("12") }
    var acknowledged by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<AccountDraft?>(null) }
    val sum = amount.toLongOrNull()
    val paymentDay = day.toIntOrNull()
    val term = months.toIntOrNull()
    val sourceAccount = source
    val funded = sum != null && sourceAccount != null && sum in MINIMUM_AMOUNT..sourceAccount.amount
    val valid = when (kind) {
        AccountKind.DEPOSIT_WITHDRAWAL -> true
        AccountKind.INSTALLMENT_SAVINGS -> funded && paymentDay != null && paymentDay in 1..31 && acknowledged
        AccountKind.TIME_DEPOSIT -> funded && term != null && term in 1..24
    }
    val draft = pending
    if (draft != null) {
        val summary = when (draft.accountType) {
            AccountKind.DEPOSIT_WITHDRAWAL -> "초기 잔액 0원으로 개설합니다."
            AccountKind.INSTALLMENT_SAVINGS -> "${draft.savingsSource}에서 ${draft.monthlySavingsAmount?.groupedDigits()}원을 먼저 납입합니다. 매월 ${draft.monthlySavingsDay}일에 자동이체됩니다."
            AccountKind.TIME_DEPOSIT -> "${draft.timeDepositSource}에서 ${draft.timeDepositAmount?.groupedDigits()}원이 출금됩니다. 만기는 ${draft.maturityMonths}개월입니다."
        }
        ConfirmAction(
            "${draft.accountType.label} 계좌를 개설할까요?", summary, "개설", { pending = null }, onUnauthorized,
            action = { api.createAccount(draft) }, onSuccess = { onSaved("계좌를 개설했습니다") },
            onUnconfirmed = { onSaved(UNCONFIRMED_CHANGE) },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("계좌 개설") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FeatureChoice(kind.label, AccountKind.entries, { it.label }, true) { kind = it }
                if (kind != AccountKind.DEPOSIT_WITHDRAWAL) {
                    if (checking.isEmpty()) Text("예·적금을 개설할 입출금 계좌가 필요합니다.")
                    AccountChoice(sourceAccount, checking, "출금 계좌 선택", true) { source = it }
                    FeatureField(amount, { amount = it.asciiDigits() }, if (kind == AccountKind.INSTALLMENT_SAVINGS) "월 납입액 (원)" else "예금 원금 (원)",
                        18, keyboardOptions = numberKeyboard)
                    Text("최소 10,000원", style = MaterialTheme.typography.bodySmall)
                    if (sum != null && sourceAccount != null && sum > sourceAccount.amount) FeatureError("선택한 계좌의 잔액이 부족합니다")
                    if (kind == AccountKind.INSTALLMENT_SAVINGS) {
                        FeatureField(day, { day = it.asciiDigits() }, "매월 자동이체일 (1~31)", 2, keyboardOptions = numberKeyboard)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(acknowledged, { acknowledged = it })
                            Text("납입일 이후 3일 내 미납 시 자동 해지되는 데 동의합니다.")
                        }
                    } else {
                        FeatureField(months, { months = it.asciiDigits() }, "만기 기간 (1~24개월)", 2, keyboardOptions = numberKeyboard)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                pending = when (kind) {
                    AccountKind.DEPOSIT_WITHDRAWAL -> AccountDraft(kind)
                    AccountKind.INSTALLMENT_SAVINGS -> AccountDraft(kind, savingsSource = sourceAccount?.account,
                        monthlySavingsAmount = sum, monthlySavingsDay = paymentDay, acceptsAutoClose = acknowledged)
                    AccountKind.TIME_DEPOSIT -> AccountDraft(kind, timeDepositSource = sourceAccount?.account, timeDepositAmount = sum, maturityMonths = term)
                }
            }) { Text("개설 확인") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun AccountActionDialog(
    api: KwanwooApi, owner: Long, account: RemoteAccount, checking: List<RemoteAccount>, action: AccountAction,
    onDismiss: () -> Unit, onSaved: (String) -> Unit, onUnauthorized: () -> Unit, recipient: TransferRecipient? = null,
) {
    val scope = rememberCoroutineScope()
    var amount by remember(account.account, action) { mutableStateOf("") }
    var destination by remember(account.account, action) { mutableStateOf("") }
    var name by remember(account.account) { mutableStateOf(account.name) }
    var settlementAccount by remember(account.account) { mutableStateOf(checking.singleOrNull()) }
    var settlement by remember(account.account) { mutableStateOf<AccountSettlement?>(null) }
    var confirmed by remember(account.account, action) { mutableStateOf(action == AccountAction.DELETE) }
    var previewing by remember(account.account) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val sum = amount.toLongOrNull()
    val recipientAccount = recipient?.account ?: destination.asciiDigits()
    val moving = action == AccountAction.TRANSFER || action == AccountAction.DEPOSIT
    val moves = if (moving) rememberMoves(owner) else null
    val target = recipientAccount.takeIf { action == AccountAction.TRANSFER }
    val retry = sum != null && moves?.pending(account.account, sum, target) == true
    val sink = settlementAccount
    val estimate = settlement
    if (confirmed) {
        val title = if (retry) "이전 요청 번호로 다시 시도할까요?" else when (action) {
            AccountAction.TRANSFER -> "이 계좌로 이체할까요?"
            AccountAction.DEPOSIT -> "입금할까요?"
            AccountAction.RENAME -> "계좌 이름을 바꿀까요?"
            AccountAction.DELETE -> "계좌를 삭제할까요?"
            AccountAction.TERMINATE -> if (estimate?.matured == true) "만기 해지할까요?" else "중도 해지할까요?"
        }
        val summary = when (action) {
            AccountAction.TRANSFER -> "출금 ${account.account}\n입금 $recipientAccount\n${sum?.groupedDigits()}원"
            AccountAction.DEPOSIT -> "${account.account}에 ${sum?.groupedDigits()}원"
            AccountAction.RENAME -> name.trim()
            AccountAction.DELETE -> "${account.name} · ${account.account}"
            AccountAction.TERMINATE -> estimate?.let {
                "원금 ${it.principal.groupedDigits()}원 + 이자 ${it.interest.groupedDigits()}원\n" +
                    "예상 정산액 ${it.settlementAmount.groupedDigits()}원\n입금 ${it.settlementAccount}\n실제 정산액은 해지 시점에 계산됩니다."
            }
        }
        var resultMessage by remember { mutableStateOf("요청을 완료했습니다") }
        ConfirmAction(title, summary, action.label, {
            if (action == AccountAction.DELETE) onDismiss() else confirmed = false
        }, onUnauthorized, action = {
            when (action) {
                AccountAction.TRANSFER, AccountAction.DEPOSIT -> {
                    val total = requireNotNull(sum)
                    val result = requireNotNull(moves).submit(account.account, total, target) { key ->
                        api.moveAccountFunds(account.account, total, target, key)
                    }
                    result.message?.let { resultMessage = it }
                }
                AccountAction.RENAME -> api.renameAccount(account.account, name.trim())
                AccountAction.DELETE -> api.removeAccount(account.account)
                AccountAction.TERMINATE -> {
                    val settled = api.terminateAccount(account.account, requireNotNull(estimate).settlementAccount)
                    resultMessage = "${settled.settlementAmount.groupedDigits()}원이 정산되었습니다"
                }
            }
        }, onSuccess = { onSaved(resultMessage) }, onUnconfirmed = { onSaved(UNCONFIRMED_CHANGE) })
        return
    }

    val valid = when (action) {
        AccountAction.TRANSFER -> recipientAccount.isNotEmpty() && account.account != recipientAccount && sum != null && sum >= MINIMUM_AMOUNT && (sum <= account.amount || retry)
        AccountAction.DEPOSIT -> sum != null && sum >= MINIMUM_AMOUNT
        AccountAction.RENAME -> name.isNotBlank() && name.trim() != account.name
        AccountAction.DELETE -> true
        AccountAction.TERMINATE -> sink != null
    }
    AlertDialog(
        onDismissRequest = { if (!previewing) onDismiss() },
        title = { Text(action.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${account.name} · ${account.account}")
                if (action == AccountAction.TRANSFER) {
                    if (recipient == null) FeatureField(destination, { destination = it }, "받는 계좌번호", 40, keyboardOptions = numberKeyboard)
                    else Text("받는 계좌 · ${recipient.name} ${recipient.account}")
                }
                if (moving) {
                    FeatureField(amount, { amount = it.asciiDigits() }, "금액 (원)", 18, keyboardOptions = numberKeyboard)
                    Text("최소 10,000원", style = MaterialTheme.typography.bodySmall)
                    if (retry) {
                        Text("결과를 확인하지 못한 거래입니다. 이미 처리됐다면 다시 반영되지 않습니다.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    } else if (action == AccountAction.TRANSFER && sum != null && sum > account.amount) {
                        FeatureError("보낼 계좌의 잔액이 부족합니다")
                    }
                }
                if (action == AccountAction.RENAME) FeatureField(name, { name = it }, "새 이름", 100)
                if (action == AccountAction.TERMINATE) {
                    AccountChoice(sink, checking, "정산받을 계좌 선택", !previewing) { settlementAccount = it }
                    if (checking.isEmpty()) Text("정산받을 입출금 계좌가 필요합니다.")
                }
                FeatureError(error)
            }
        },
        confirmButton = {
            TextButton(enabled = valid && !previewing, onClick = {
                if (action != AccountAction.TERMINATE) {
                    confirmed = true
                } else if (sink != null && !previewing) scope.launch {
                    previewing = true
                    error = null
                    try {
                        settlement = api.previewSettlement(account.account, sink.account)
                        confirmed = true
                    } catch (exception: Exception) {
                        error = exception.requestError("해지 정산액을 확인하지 못했습니다", onUnauthorized)
                    } finally {
                        previewing = false
                    }
                }
            }) { Text(if (previewing) "확인 중…" else if (action == AccountAction.TERMINATE) "정산 미리보기" else "확인") }
        },
        dismissButton = { TextButton(enabled = !previewing, onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun AccountChoice(
    selected: RemoteAccount?, accounts: List<RemoteAccount>, placeholder: String, enabled: Boolean, onSelect: (RemoteAccount) -> Unit,
) {
    FeatureChoice(selected?.name ?: placeholder, accounts, { "${it.name} · ${it.account}" }, enabled && accounts.isNotEmpty(), onSelect)
    selected?.let { Text("${it.account} · 잔액 ${it.amount.groupedDigits()}원", style = MaterialTheme.typography.bodySmall) }
}

private fun String.asciiDigits(): String = filter { it in '0'..'9' }

@Composable
internal fun TransferScreen(
    api: KwanwooApi, owner: Long, recipientEmail: String, recipientName: String, onBack: () -> Unit,
    onChanged: () -> Unit, onUnauthorized: () -> Unit,
) {
    var recipients by remember(recipientEmail) { mutableStateOf<List<TransferRecipient>?>(null) }
    var sources by remember(recipientEmail) { mutableStateOf<List<RemoteAccount>?>(null) }
    var recipient by remember(recipientEmail) { mutableStateOf<TransferRecipient?>(null) }
    var source by remember(recipientEmail) { mutableStateOf<RemoteAccount?>(null) }
    var editing by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(recipientEmail, revision) {
        error = null
        try {
            val destinations = api.loadRecipients(recipientEmail)
            val checking = api.loadAccounts().list.filter {
                it.accountType == AccountKind.DEPOSIT_WITHDRAWAL.name && it.accountStatus == "ACTIVE"
            }
            recipients = destinations
            sources = checking
            recipient = destinations.firstOrNull { it.account == recipient?.account } ?: destinations.singleOrNull()
            source = checking.firstOrNull { it.account == source?.account } ?: checking.singleOrNull()
        } catch (exception: Exception) {
            error = exception.requestError("이체할 계좌를 불러오지 못했습니다", onUnauthorized)
        }
    }
    val destination = recipient
    val paying = source
    FeaturePage("회원에게 이체", onBack, subtitle = recipientName) {
        FeatureForm {
            FeatureError(error) { revision++ }
            result?.let { Text(it) }
            if (error == null && (recipients == null || sources == null)) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (recipients?.isEmpty() == true) Text("상대 회원의 받을 계좌가 없습니다")
            if (sources?.isEmpty() == true) Text("보낼 입출금 계좌가 없습니다")
            if (!recipients.isNullOrEmpty()) {
                FeatureChoice(destination?.let { "받는 계좌 ${it.name} ${it.account}" } ?: "받는 계좌 선택",
                    recipients.orEmpty(), { "${it.name} · ${it.type} · ${it.account}" }, error == null) { recipient = it }
            }
            if (!sources.isNullOrEmpty()) AccountChoice(paying, sources.orEmpty(), "출금 계좌 선택", error == null) { source = it }
            TextButton(enabled = destination != null && paying != null && error == null, onClick = { editing = true }) { Text("금액 입력") }
        }
    }
    if (editing && paying != null && destination != null) {
        AccountActionDialog(
            api, owner, paying, emptyList(), AccountAction.TRANSFER, { editing = false },
            onSaved = { result = it; editing = false; revision++; onChanged() },
            onUnauthorized = onUnauthorized, recipient = destination,
        )
    }
}
