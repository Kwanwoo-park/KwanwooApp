package com.kwanwoo.app.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.requestError

@Composable
internal fun TransactionScreen(account: String, name: String?, api: KwanwooApi, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    var page by remember(account) { mutableIntStateOf(0) }
    var retry by remember(account) { mutableIntStateOf(0) }
    var loading by remember(account, page) { mutableStateOf(true) }
    var result by remember(account, page) { mutableStateOf<TransactionPage?>(null) }
    var error by remember(account, page) { mutableStateOf<String?>(null) }
    var cancel by remember(account) { mutableStateOf<RemoteTransaction?>(null) }
    var cancellationStatus by remember(account) { mutableStateOf<String?>(null) }

    SystemBackHandler(onBack)

    LaunchedEffect(account, page, retry) {
        loading = true
        error = null
        try {
            result = api.loadTransactions(account, page)
        } catch (exception: Exception) {
            error = exception.requestError("거래 내역을 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        AppHeader(
            title = "거래 내역",
            subtitle = name?.takeIf { it.isNotBlank() } ?: account,
            leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            trailing = { TextButton(enabled = !loading, onClick = { retry++ }) { Text("새로고침") } },
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        cancellationStatus?.let { Text(it, modifier = Modifier.padding(horizontal = 16.dp)) }
        val current = result
        LazyColumn(
            modifier = Modifier.weight(1f), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!loading && error == null && current?.list.isNullOrEmpty()) item { Text("거래 내역이 없습니다") }
            items(current?.list.orEmpty(), key = { it.id }) { transaction ->
                TransactionRow(transaction, account) { cancel = transaction }
            }
        }
        if (current != null && current.totalPages > 1) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !loading && current.hasPrevious, onClick = { page-- }) { Text("이전") }
                Text("${current.page + 1} / ${current.totalPages}", style = MaterialTheme.typography.labelLarge)
                TextButton(enabled = !loading && current.hasNext, onClick = { page++ }) { Text("다음") }
            }
        }
    }
    cancel?.let { transaction ->
        ConfirmAction(
            "이 거래를 취소할까요?", "거래 금액 ${transaction.amount.groupedDigits()}원",
            confirmLabel = "거래 취소", onDismiss = { cancel = null }, onUnauthorized = onUnauthorized,
            action = { api.cancelTransaction(transaction.id) },
            onSuccess = { cancel = null; cancellationStatus = "거래를 취소했습니다"; retry++ },
            onUnconfirmed = { cancel = null; cancellationStatus = "응답을 받지 못했습니다. 거래 상태를 다시 확인합니다."; retry++ },
        )
    }
}

@Composable
private fun TransactionRow(transaction: RemoteTransaction, account: String, onCancel: () -> Unit) {
    val sign = when (account) {
        transaction.depositAccount -> if (transaction.withdrawalAccount == account) "" else "+"
        transaction.withdrawalAccount -> "−"
        else -> ""
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(transaction.typeLabel(), modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text("$sign${transaction.amount.groupedDigits()}원", fontWeight = FontWeight.SemiBold)
            }
            Text("${transaction.transactionTime.replace('T', ' ').take(16)} · ${transaction.statusLabel()}", style = MaterialTheme.typography.labelMedium)
            transaction.counterpartyName?.takeIf { it.isNotBlank() }?.let { Text(it) }
            transaction.withdrawalAccount?.let { Text("출금 $it", style = MaterialTheme.typography.bodySmall) }
            transaction.depositAccount?.let { Text("입금 $it", style = MaterialTheme.typography.bodySmall) }
            if (transaction.fee > 0) Text("수수료 ${transaction.fee.groupedDigits()}원", style = MaterialTheme.typography.bodySmall)
            transaction.memo?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (transaction.cancelable) TextButton(onClick = onCancel) { Text("거래 취소") }
        }
    }
}

private fun RemoteTransaction.typeLabel(): String = when (transactionType) {
    "TRANSFER" -> "이체"
    "DEPOSIT" -> "입금"
    "WITHDRAWAL" -> "출금"
    "PAYMENT" -> when {
        paymentPurpose == "SUPPORT" -> if (withdrawalAccount != null) "후원 보냄" else "후원 받음"
        paymentPurpose == "SPLIT" -> if (withdrawalAccount != null) "더치페이 납부" else "더치페이 정산 입금"
        paymentPurpose == "TEMPLATE_REFUND" -> if (withdrawalAccount!=null) "템플릿 환불 지급" else "템플릿 환불 입금"
        paymentPurpose != "TEMPLATE" -> "결제"
        withdrawalAccount != null -> "템플릿 구매"
        else -> "템플릿 판매 정산"
    }
    "REFUND" -> "환불"
    "FEE" -> "수수료"
    "CANCEL" -> "취소"
    "INTEREST" -> "이자"
    "TERMINATION" -> "해지 정산"
    "SAVINGS_PAYMENT" -> "적금 자동이체"
    "TIME_DEPOSIT_OPENING" -> "예금 개설 입금"
    else -> "거래"
}

private fun RemoteTransaction.statusLabel(): String = when (transactionStatus) {
    "COMPLETED" -> "완료"
    "PENDING" -> "대기"
    "FAILED" -> "실패"
    "CANCELED" -> "취소"
    else -> "상태 확인 필요"
}
