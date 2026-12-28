package com.kwanwoo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.ui.model.Screen

internal enum class LockMode(val label: String) {
    OFF("사용 안 함"),
    ALL("앱 전체"),
    PRIVATE("메모와 계좌"),
    MEMO("메모"),
    ACCOUNT("계좌"),
}

// Each platform completes the specific request it received, even if a newer prompt has opened.
class UnlockRequest internal constructor(private val onResult: (UnlockRequest, Boolean) -> Unit) {
    fun complete(success: Boolean) = onResult(this, success)
}

internal class DeviceLock(
    saved: String = LockMode.OFF.name,
    private val prompt: (UnlockRequest) -> Unit = { it.complete(false) },
    private val save: (String) -> Unit = {},
) {
    var mode by mutableStateOf(LockMode.entries.find { it.name == saved } ?: LockMode.OFF)
        private set
    var unlocked by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var pending by mutableStateOf<UnlockRequest?>(null)
    val busy get() = pending != null

    fun request(desired: LockMode = mode) {
        if (busy) return
        failed = false
        val request = UnlockRequest { source, success ->
            if (source === pending) finish(desired, success)
        }
        pending = request
        prompt(request)
    }

    private fun finish(desired: LockMode, success: Boolean) {
        pending = null
        failed = !success
        if (!success) return

        val changing = desired != mode
        if (changing) save(desired.name)
        mode = desired
        // Changing a section's setting outside that section must not unlock its next visit.
        unlocked = !changing || mode == LockMode.ALL
    }

    fun reset() {
        pending = null
        unlocked = false
        failed = false
    }
}

internal fun needsLock(mode: LockMode, screen: Screen, feature: FeatureRoute?): Boolean {
    val memo = screen == Screen.Memos || when (feature) {
        FeatureRoute.Library, is FeatureRoute.SharedMemo, is FeatureRoute.SavedMemo,
        is FeatureRoute.LocalMemo, is FeatureRoute.Studio -> true
        is FeatureRoute.Admin -> true
        is FeatureRoute.Videos -> feature.admin
        else -> false
    }
    val account = screen == Screen.Account || screen == Screen.AccountTransactions ||
        feature is FeatureRoute.BoardPayment || feature is FeatureRoute.Purchases || feature is FeatureRoute.Payments ||
        feature is FeatureRoute.AccountManagement || feature is FeatureRoute.Transaction || feature is FeatureRoute.Transfer
    return when (mode) {
        LockMode.OFF -> false
        LockMode.ALL -> true
        LockMode.PRIVATE -> memo || account
        LockMode.MEMO -> memo
        LockMode.ACCOUNT -> account
    }
}
