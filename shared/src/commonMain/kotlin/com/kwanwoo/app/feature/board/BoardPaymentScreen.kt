package com.kwanwoo.app.feature.board

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.design.PreferenceSwitch
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.rememberPanel

@Composable
internal fun SaleFields(
    terms: SaleTerms?, payout: PayoutSelection?, enabled: Boolean,
    change: (SaleTerms?) -> Unit, choose: () -> Unit,
) {
    PreferenceSwitch("유료 게시글", terms != null, enabled, "유료", "무료") { change(if (it) SaleTerms() else null) }
    if (terms == null) return
    OutlinedTextField(
        terms.price, { value -> if (value.length <= 7 && value.all { it in '0'..'9' }) change(terms.copy(price = value)) },
        Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        label = { Text("판매가 · 1~1,000,000원") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = terms.price.isNotEmpty() && terms.price.toLongOrNull() !in 1L..1_000_000L,
    )
    FeatureField(terms.preview, { change(terms.copy(preview = it)) }, "구매 전에 보여 줄 소개", 80, enabled, multiline = true)
    OutlinedButton(onClick = choose, enabled = enabled) {
        Text(if (payout == null) "정산 계좌 선택" else "정산 계좌 · 끝자리 ${payout.account.takeLast(4)} 변경")
    }
    Text("본문과 사진은 구매한 사람에게만 보입니다. 게시 후 가격과 정산 계좌는 바꿀 수 없어요.",
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun BoardPaymentScreen(
    api: KwanwooApi, postId: Long?, detail: Post?, back: () -> Unit, unauthorized: () -> Unit,
    select: (String) -> Unit, manage: () -> Unit, refreshPost: (Receipt?) -> Unit,
) {
    val panel = rememberPanel(api, unauthorized)
    val post = detail?.takeIf { it.id == postId && it.locked && it.price in 1L..1_000_000L }
    FeaturePage(if (postId == null) "정산 계좌 선택" else "게시글 구매", back) {
        FeatureForm {
            if (postId != null && post == null) {
                Text("게시글을 다시 열고 구매 가능 여부를 확인해 주세요.")
                OutlinedButton(onClick = { refreshPost(null) }) { Text("글 새로고침") }
                return@FeatureForm
            }
            if (post != null) {
                Text(post.author, style = MaterialTheme.typography.labelLarge)
                Text(post.preview, style = MaterialTheme.typography.titleLarge)
                Text("사진 ${post.photoCount}장 · ${post.price.groupedDigits()}원")
                Text("구매는 취소할 수 없으며 글이 삭제되거나 공개 범위가 바뀌면 열람이 제한될 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
            }
            Text(if (post == null) "판매 대금을 받을 입출금 계좌를 선택해 주세요." else "결제할 입출금 계좌를 선택해 주세요.")
            panel.Load(postId ?: 0L, { checkout() }) { checkout ->
                var selected by remember(checkout, post) { mutableStateOf<PurchaseAccount?>(null) }
                if (checkout.accounts.isEmpty()) Text("사용 가능한 입출금 계좌가 없습니다. 계좌 관리에서 개설해 주세요.")
                checkout.accounts.forEach { option ->
                    val remaining = option.amount - (post?.price ?: 0L)
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { if (post == null) select(option.account) else selected = option },
                        enabled = post == null || remaining >= 0,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text("${option.name} · ${option.account}")
                            Text("잔액 ${option.amount.groupedDigits()}원")
                            if (post != null && remaining < 0) Text("${(-remaining).groupedDigits()}원 부족")
                        }
                    }
                }
                Row {
                    TextButton(onClick = panel::reload) { Text("계좌 새로고침") }
                    TextButton(onClick = manage) { Text("계좌 관리") }
                }
                if (post != null) TextButton(onClick = { refreshPost(null) }) { Text("글과 가격 다시 확인") }
                val debit = selected
                if (post != null && debit != null) {
                    var receipt by remember(debit) { mutableStateOf<Receipt?>(null) }
                    var unknown by remember(debit) { mutableStateOf(false) }
                    if (unknown) {
                        AlertDialog(
                            onDismissRequest = { refreshPost(null) }, title = { Text("결제 결과를 확인할 수 없어요") },
                            text = { Text("다시 결제하기 전에 글과 계좌 거래 내역을 확인해 주세요.") },
                            confirmButton = { TextButton(onClick = { refreshPost(null) }) { Text("글 새로고침") } },
                        )
                    } else ConfirmAction(
                        title = "${post.price.groupedDigits()}원을 결제할까요?",
                        message = "${post.author}님의 게시글 #${post.id}\n${debit.name} · ${debit.account}\n" +
                            "결제 후 잔액 ${(debit.amount - post.price).groupedDigits()}원",
                        confirmLabel = "결제하고 열기", onDismiss = { selected = null }, onUnauthorized = unauthorized,
                        action = { receipt = api.purchaseBoard(checkout, post.id, debit.account, post.price) },
                        onSuccess = { refreshPost(receipt) }, onUnconfirmed = { unknown = true },
                    )
                }
            }
        }
    }
}

@Composable
internal fun PurchasesScreen(
    api: KwanwooApi, page: Int, changePage: (Int) -> Unit, open: (Long) -> Unit,
    back: () -> Unit, unauthorized: () -> Unit,
) {
    val panel = rememberPanel(api, unauthorized)
    FeaturePage("구매한 글", back, trailing = { TextButton(onClick = panel::reload) { Text("새로고침") } }) {
        key(page) {
            FeatureForm {
                Text("지금 열람할 수 있는 글을 최근 구매 순으로 표시합니다. 전체 결제 내역은 계좌에서 확인할 수 있어요.")
                panel.Load(page, { purchasedBoards(page) }) { result ->
                    if (result.posts.isEmpty()) Text("표시할 구매 기록이 없어요.")
                    result.posts.forEach { item ->
                        OutlinedCard(onClick = { open(item.id) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(item.info, style = MaterialTheme.typography.labelMedium)
                                Text(item.preview, style = MaterialTheme.typography.titleMedium)
                                Text("${item.amount} · 다시 읽기", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { changePage(page - 1) }, enabled = page > 0) { Text("이전") }
                        TextButton(onClick = { changePage(page + 1) }, enabled = result.hasNext) { Text("다음") }
                    }
                }
            }
        }
    }
}
