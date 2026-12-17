package com.kwanwoo.app.feature.account

import com.kwanwoo.app.data.RemoteAccount

internal enum class AccountAction(val label: String) {
    TRANSFER("이체"), DEPOSIT("입금"), RENAME("이름 변경"), DELETE("계좌 삭제"), TERMINATE("해지"),
}

private val RemoteAccount.kind: AccountKind?
    get() = AccountKind.entries.firstOrNull { it.name == accountType }

internal val RemoteAccount.typeLabel: String
    get() = accountTypeName.ifBlank { kind?.label ?: accountType }

internal val RemoteAccount.isActiveChecking: Boolean
    get() = accountStatus == "ACTIVE" && kind == AccountKind.DEPOSIT_WITHDRAWAL

internal val RemoteAccount.canTransfer: Boolean
    get() = isActiveChecking && outgoingTransferAllowed != false

internal val RemoteAccount.canDeposit: Boolean
    get() = accountStatus == "ACTIVE" && (depositAllowed ?: (kind != AccountKind.TIME_DEPOSIT))

internal fun RemoteAccount.managementActions(): List<AccountAction> = buildList {
    val checking = kind == AccountKind.DEPOSIT_WITHDRAWAL
    add(AccountAction.RENAME)
    if (canTransfer) add(AccountAction.TRANSFER)
    if (canDeposit) add(AccountAction.DEPOSIT)
    if (amount == 0L && (checking || accountStatus == "TERMINATED")) add(AccountAction.DELETE)
    if (!checking && (accountStatus == "ACTIVE" || accountStatus == "MATURED")) add(AccountAction.TERMINATE)
}

internal fun RemoteAccount.interestDetails(): List<String> = buildList {
    val type = kind
    if (type == AccountKind.DEPOSIT_WITHDRAWAL) return@buildList
    add("연 $annualRatePercent%")
    maturityAt?.let { add("만기 ${it.take(10)}") }
    estimatedInterest?.let {
        val label = if (accountStatus == "TERMINATED") "지급 이자" else "예상 이자"
        add("$label ${it.groupedDigits()}원")
    }
    if (type == AccountKind.INSTALLMENT_SAVINGS) {
        monthlySavingsDay?.let { day ->
            val amountLabel = monthlySavingsAmount?.let { " ${it.groupedDigits()}원" }.orEmpty()
            add("매월 ${day}일 자동이체$amountLabel")
        }
        savingsSource?.let { add("자동이체 출금 계좌 $it") }
        nextPaymentDate?.let { add("다음 납입일 $it") }
    }
    if (type == AccountKind.TIME_DEPOSIT) {
        maturityMonths?.let { add("약정 기간 ${it}개월") }
    }
}
