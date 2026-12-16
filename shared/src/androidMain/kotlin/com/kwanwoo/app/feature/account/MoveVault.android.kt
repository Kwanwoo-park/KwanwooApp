package com.kwanwoo.app.feature.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.kwanwoo.app.core.network.serverStorage
import com.liftric.kvault.KVault

@Composable
internal actual fun rememberMoveVault(): KVault {
    val app = LocalContext.current.applicationContext
    return remember(app) { KVault(app, serverStorage("kwanwoo_pending_moves")) }
}
