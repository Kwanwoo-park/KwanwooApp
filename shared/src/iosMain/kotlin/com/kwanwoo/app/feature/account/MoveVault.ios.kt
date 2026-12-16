package com.kwanwoo.app.feature.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kwanwoo.app.core.network.serverStorage
import com.liftric.kvault.KVault

@Composable
internal actual fun rememberMoveVault(): KVault = remember {
    KVault(serviceName = serverStorage("com.kwanwoo.app.pending-moves"))
}
