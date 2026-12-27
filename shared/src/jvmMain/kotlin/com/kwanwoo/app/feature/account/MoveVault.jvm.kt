package com.kwanwoo.app.feature.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kwanwoo.app.data.SecureVault
import com.kwanwoo.app.data.WindowsVault
import com.kwanwoo.app.data.windowsDirectory

@Composable
internal actual fun rememberMoveVault(): SecureVault = remember {
    WindowsVault(windowsDirectory.resolve("pending-moves.dat")).vault
}
