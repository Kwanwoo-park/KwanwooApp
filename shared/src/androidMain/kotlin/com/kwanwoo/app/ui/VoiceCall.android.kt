package com.kwanwoo.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.expiredStudyCookie
import com.kwanwoo.app.data.isLocalizedDenial
import com.kwanwoo.app.data.studyAccessCookie
import com.kwanwoo.app.data.studyHost

private val callMediaPermissions = mapOf(
    PermissionRequest.RESOURCE_AUDIO_CAPTURE to Manifest.permission.RECORD_AUDIO,
    PermissionRequest.RESOURCE_VIDEO_CAPTURE to Manifest.permission.CAMERA,
)

@Composable
internal actual fun CallWebContent(
    url: String, token: String, modifier: Modifier, onReady: () -> Unit, onError: (String) -> Unit,
    keepGameSession: Boolean,
) {
    val context = LocalContext.current
    val ready by rememberUpdatedState(onReady)
    val failed by rememberUpdatedState(onError)
    val keepSession by rememberUpdatedState(keepGameSession)
    var released by remember(url) { mutableStateOf(false) }
    var mediaRequest by remember(url) { mutableStateOf<PermissionRequest?>(null) }
    var requestingPermissions by remember(url) { mutableStateOf(false) }
    fun hasPermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    val launchPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        mediaRequest?.let { request ->
            val allowed = request.resources.all { resource -> callMediaPermissions[resource]?.let(::hasPermission) == true }
            if (allowed && !released) request.grant(request.resources)
            else request.deny()
        }
        mediaRequest = null
        requestingPermissions = false
    }
    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            WebView(viewContext).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mediaPlaybackRequiresUserGesture = false
                var showingAccessDenial = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame || isVoicePage(request.url.toString(), url)) return false
                        if (request.url.path == "/member/login" || request.url.path == "/chat/chatList") {
                            failed("채팅방 인증을 갱신해 주세요")
                        }
                        return true
                    }

                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        showingAccessDenial = false
                    }

                    override fun onPageFinished(view: WebView, loadedUrl: String?) {
                        if (isVoicePage(loadedUrl, url) && !released) {
                            if (!showingAccessDenial) view.evaluateJavascript(voicePageStyle, null)
                            ready()
                        }
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame && !released) failed("통화 화면을 불러오지 못했습니다")
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                        if (!request.isForMainFrame || released) return
                        val headers = errorResponse.responseHeaders.orEmpty()
                        val language = headers.entries
                            .firstOrNull { it.key.equals("Content-Language", ignoreCase = true) }?.value
                        val contentType = errorResponse.mimeType
                            ?: headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                        showingAccessDenial = isVoicePage(request.url.toString(), url) &&
                            isLocalizedDenial(errorResponse.statusCode, contentType, language)
                        if (!showingAccessDenial) failed("통화 서버에 연결하지 못했습니다")
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) {
                        val origin = request.origin
                        val authorized = !released && !showingAccessDenial && isVoicePage(this@apply.url, url) &&
                            origin.scheme == "https" && origin.host == studyHost && origin.port in listOf(-1, 443)
                        val permissions = request.resources.mapNotNull(callMediaPermissions::get)
                        if (!authorized || requestingPermissions || permissions.isEmpty() || permissions.size != request.resources.size) {
                            request.deny()
                        } else {
                            val missing = permissions.distinct().filterNot(::hasPermission)
                            if (missing.isEmpty()) request.grant(request.resources)
                            else {
                                mediaRequest = request
                                requestingPermissions = true
                                launchPermission.launch(missing.toTypedArray())
                            }
                        }
                    }

                    override fun onPermissionRequestCanceled(request: PermissionRequest) {
                        if (mediaRequest === request) mediaRequest = null
                    }
                }
                val cookies = CookieManager.getInstance()
                cookies.setAcceptThirdPartyCookies(this, false)
                cookies.setCookie(KwanwooApi.BASE_URL, studyAccessCookie(token)) { installed ->
                    if (!released) {
                        if (installed) loadUrl(url)
                        else failed("통화 인증을 준비하지 못했습니다")
                    }
                }
            }
        },
        onRelease = { view ->
            released = true
            mediaRequest?.deny()
            mediaRequest = null
            // The open game and call WebViews share the Android cookie store.
            if (!keepSession) {
                CookieManager.getInstance().setCookie(KwanwooApi.BASE_URL, expiredStudyCookie("access_token"))
            }
            var destroyed = false
            val destroy = {
                if (!destroyed) {
                    destroyed = true
                    view.stopLoading()
                    view.destroy()
                }
            }
            if (isVoicePage(view.url, url)) {
                view.evaluateJavascript(closeVoicePage) { destroy() }
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ destroy() }, 500)
            } else destroy()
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
