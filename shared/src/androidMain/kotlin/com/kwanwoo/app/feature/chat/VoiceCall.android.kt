package com.kwanwoo.app.feature.chat

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberShareLink(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { link ->
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, link)
            }
            context.startActivity(Intent.createChooser(share, "채팅방 초대 링크"))
        }
    }
}
