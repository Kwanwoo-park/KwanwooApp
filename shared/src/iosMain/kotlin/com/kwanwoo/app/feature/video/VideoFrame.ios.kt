@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.kwanwoo.app.feature.video

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.cValue
import kotlinx.coroutines.delay
import platform.CoreGraphics.CGRect
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.*

@Composable
internal actual fun VideoFrame(page: String, script: () -> String, sample: (String) -> Unit) {
    val report by rememberUpdatedState(sample)
    val command by rememberUpdatedState(script)
    val web = remember(page) {
        val options = WKWebViewConfiguration().apply {
            allowsInlineMediaPlayback = true
            mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone
            websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
        }
        WKWebView(cValue<CGRect>(), options).apply {
            loadRequest(NSURLRequest.requestWithURL(NSURL.URLWithString(page)!!))
        }
    }
    UIKitView(factory = { web }, modifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f),
        onRelease = { it.stopLoading(); it.loadHTMLString("", null) })
    LaunchedEffect(web) {
        while (true) {
            delay(750)
            val address = web.URL?.absoluteString ?: continue
            if (address != page) { report("error"); return@LaunchedEffect }
            web.evaluateJavaScript(command()) { value, _ -> (value as? String)?.let(report) }
        }
    }
}
