package com.kwanwoo.app.feature.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.model.Account
import com.kwanwoo.app.ui.model.toUiAccount
import com.kwanwoo.app.ui.requestError

internal class AccountListState(
    private val api: KwanwooApi,
    private val onUnauthorized: () -> Unit,
) {
    var items by mutableStateOf(emptyList<Account>())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun load() {
        loading = true
        error = null
        try {
            items = api.loadAccounts().list.map { it.toUiAccount() }
        } catch (exception: Exception) {
            error = exception.requestError("계좌를 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }
}
