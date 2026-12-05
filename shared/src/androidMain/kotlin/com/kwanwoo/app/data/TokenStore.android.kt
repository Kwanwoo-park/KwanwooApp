package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.liftric.kvault.KVault

@Composable
actual fun rememberTokenStore(): TokenStore {
    val context = LocalContext.current.applicationContext
    return remember(context) { VaultTokenStore(KVault(context, "kwanwoo_app_tokens")) }
}
