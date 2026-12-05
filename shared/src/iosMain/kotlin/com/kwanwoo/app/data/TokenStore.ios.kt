package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.liftric.kvault.KVault

@Composable
actual fun rememberTokenStore(): TokenStore = remember { VaultTokenStore(KVault(serviceName = "com.kwanwoo.app")) }
