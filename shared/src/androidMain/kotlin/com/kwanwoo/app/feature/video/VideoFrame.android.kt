package com.kwanwoo.app.feature.video

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal actual fun VideoFrame(page: String, script: () -> String, sample: (String) -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    val report by rememberUpdatedState(sample)
    val command by rememberUpdatedState(script)
    AndroidView(factory = { context ->
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    request.isForMainFrame && request.url.toString() != page
            }
            web = this
            loadUrl(page)
        }
    }, modifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f), onRelease = {
        web = null
        it.stopLoading()
        it.destroy()
    })
    LaunchedEffect(web) {
        val view = web ?: return@LaunchedEffect
        while (true) {
            delay(750)
            if (view.url == page) view.evaluateJavascript(command()) { value ->
                if (web === view) report(value.trim('"'))
            }
        }
    }
}
