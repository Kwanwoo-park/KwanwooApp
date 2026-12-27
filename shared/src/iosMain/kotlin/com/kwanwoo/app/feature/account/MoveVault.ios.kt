package com.kwanwoo.app.feature.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kwanwoo.app.core.network.serverStorage
import com.kwanwoo.app.data.SecureVault
import com.kwanwoo.app.data.asSecureVault
import com.liftric.kvault.KVault

@Composable
internal actual fun rememberMoveVault(): SecureVault = remember {
    KVault(serviceName = serverStorage("com.kwanwoo.app.pending-moves")).asSecureVault()
}
