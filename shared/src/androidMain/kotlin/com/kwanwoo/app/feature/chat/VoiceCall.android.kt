package com.kwanwoo.app.feature.chat

import android.content.Intent
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.expiredStudyCookie
import com.kwanwoo.app.core.network.isLocalizedDenial
import com.kwanwoo.app.core.network.requestLimitError
import com.kwanwoo.app.core.network.studyAccessCookie
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.closeStudyPage
import com.kwanwoo.app.ui.rememberMediaAccess

@Composable
internal actual fun CallWebContent(
    url: String, token: String, modifier: Modifier, onReady: () -> Unit, onError: (ApiException) -> Unit,
    keepGameSession: Boolean,
) {
    val media = rememberMediaAccess(allowCamera = true)
    val ready by rememberUpdatedState(onReady)
    val failed by rememberUpdatedState(onError)
    val keepSession by rememberUpdatedState(keepGameSession)
    var released by remember(url) { mutableStateOf(false) }
    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            WebView(viewContext).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mediaPlaybackRequiresUserGesture = false
                var showsDenialPage = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame || isVoicePage(request.url.toString(), url)) return false
                        if (request.url.path == "/member/login" || request.url.path == "/chat/chatList") {
                            failed(ApiException("채팅방 인증을 갱신해 주세요"))
                        }
                        return true
                    }

                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        showsDenialPage = false
                    }

                    override fun onPageFinished(view: WebView, loadedUrl: String?) {
                        if (isVoicePage(loadedUrl, url) && !released) {
                            if (!showsDenialPage) view.evaluateJavascript(voicePageStyle, null)
                            ready()
                        }
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame && !released) failed(ApiException("통화 화면을 불러오지 못했습니다"))
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                        if (!request.isForMainFrame || released) return
                        val headers = errorResponse.responseHeaders.orEmpty()
                        val language = headers.entries
                            .firstOrNull { it.key.equals("Content-Language", ignoreCase = true) }?.value
                        val contentType = errorResponse.mimeType
                            ?: headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                        showsDenialPage = isVoicePage(request.url.toString(), url) &&
                            isLocalizedDenial(errorResponse.statusCode, contentType, language)
                        if (!showsDenialPage) {
                            val retryAfter = headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value
                            failed(requestLimitError(errorResponse.statusCode, retryAfter) ?: ApiException("통화 서버에 연결하지 못했습니다"))
                        }
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) {
                        media.request(request) { !released && !showsDenialPage && isVoicePage(this@apply.url, url) }
                    }

                    override fun onPermissionRequestCanceled(request: PermissionRequest) = media.cancel(request)
                }
                val cookies = CookieManager.getInstance()
                cookies.setAcceptThirdPartyCookies(this, false)
                cookies.setCookie(KwanwooApi.BASE_URL, studyAccessCookie(token)) { installed ->
                    if (!released) {
                        if (installed) loadUrl(url)
                        else failed(ApiException("통화 인증을 준비하지 못했습니다"))
                    }
                }
            }
        },
        onRelease = { view ->
            released = true
            // The open game and call WebViews share the Android cookie store.
            if (!keepSession) {
                CookieManager.getInstance().setCookie(KwanwooApi.BASE_URL, expiredStudyCookie("access_token"))
            }
            view.closeStudyPage(isVoicePage(view.url, url))
        },
    )
}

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
