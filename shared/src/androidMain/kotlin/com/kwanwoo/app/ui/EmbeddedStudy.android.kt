package com.kwanwoo.app.ui

import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.kwanwoo.app.core.network.expiredStudyCookie
import com.kwanwoo.app.core.network.requestLimitError
import com.kwanwoo.app.core.network.studyAccessCookie
import com.kwanwoo.app.core.network.studyUrl
import com.kwanwoo.app.data.DownloadedStudyFile
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.StudyFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun EmbeddedStudyContent(
    page: EmbeddedPage, address: String, token: String?, callbacks: SiteCallbacks, modifier: Modifier,
) {
    val actions by rememberUpdatedState(callbacks)
    val background = MaterialTheme.colorScheme.background.toArgb()
    var appliedDark by remember { mutableStateOf<Boolean?>(null) }
    var released by remember { mutableStateOf(false) }
    var requestedToken by remember { mutableStateOf(token) }
    var fullScreen by remember { mutableStateOf<Dialog?>(null) }
    val microphone = rememberMediaAccess(allowCamera = false)
    var chooser by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        chooser?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        chooser = null
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                if (page == EmbeddedPage.ROOFTOP || page == EmbeddedPage.RECOMMENDATION) {
                    settings.mediaPlaybackRequiresUserGesture = false
                }
                var pageError = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame) return false
                        val original = request.url.toString()
                        val destination = upgradeStudyUrl(original)
                        if (!actions.permitsPage(page, destination, request.hasGesture())) return true
                        if (destination == original) return false
                        if (request.method == "GET") view.post { if (!released) view.loadUrl(destination) }
                        else actions.onError("보안 연결에서 요청을 다시 진행해 주세요")
                        return true
                    }

                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        pageError = false
                        if (!released) actions.onLoading(true)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        if (released) return
                        if (url?.let(page::permits) == true) {
                            view.evaluateJavascript(actions.themeScript(), null)
                            if (page == EmbeddedPage.PORTFOLIO) view.evaluateJavascript(savePdfScript, null)
                        }
                        actions.onLoading(false)
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame && !released) {
                            pageError = true
                            actions.onError("페이지를 열지 못했습니다")
                        }
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                        if (!request.isForMainFrame || released) return
                        pageError = true
                        val retryAfter = errorResponse.responseHeaders.orEmpty().entries
                            .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value
                        requestLimitError(errorResponse.statusCode, retryAfter)?.let(actions.onLimited)
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                        val path = this@apply.url?.let(::studyUrl)?.encodedPath
                        val video = page == EmbeddedPage.RECOMMENDATION && path == page.path
                        val preview = page == EmbeddedPage.ADMIN && path == "/admin/recommendation"
                        if (released || pageError || fullScreen != null || (!video && !preview)) {
                            callback.onCustomViewHidden()
                            return
                        }
                        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                        fullScreen = dialog
                        dialog.setContentView(view)
                        dialog.setOnDismissListener {
                            fullScreen = null
                            callback.onCustomViewHidden()
                        }
                        dialog.show()
                    }

                    override fun onHideCustomView() {
                        fullScreen?.dismiss()
                    }

                    override fun onPermissionRequest(request: PermissionRequest) {
                        microphone.request(request) {
                            !released && !pageError && page == EmbeddedPage.ROOFTOP && this@apply.url?.let(page::permits) == true
                        }
                    }

                    override fun onPermissionRequestCanceled(request: PermissionRequest) = microphone.cancel(request)

                    override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                        if (!released && page == EmbeddedPage.ADMIN && view.url?.let(page::permits) == true) {
                            chooser?.onReceiveValue(null)
                            chooser = callback
                            runCatching { choose.launch(params.createIntent()) }.onFailure {
                                chooser?.onReceiveValue(null)
                                chooser = null
                                actions.onError("파일 선택기를 열지 못했습니다")
                            }
                        } else callback.onReceiveValue(null)
                        return true
                    }

                    override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean =
                        showPrompt(url, SitePrompt(message, { result.confirm() }, result::cancel))

                    override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean =
                        showPrompt(url, SitePrompt(message, { result.confirm() }, result::cancel, canCancel = true))

                    override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean =
                        showPrompt(url, SitePrompt(message, result::confirm, result::cancel, defaultValue.orEmpty(), true))

                    private fun showPrompt(url: String, prompt: SitePrompt): Boolean {
                        if (!released && page.permits(url)) actions.onPrompt(prompt) else prompt.cancel()
                        return true
                    }
                }
                setDownloadListener { url, _, _, _, _ ->
                    StudyFile.fromUrl(url.orEmpty(), page)?.let(actions.onDownload)
                }
                val cookies = CookieManager.getInstance()
                cookies.setAcceptThirdPartyCookies(this, false)
                cookies.clearStudyCookies()
                val accessCookie = token?.let(::studyAccessCookie) ?: expiredStudyCookie("access_token")
                cookies.setCookie(KwanwooApi.BASE_URL, accessCookie) { installed ->
                    if (!released && page.permits(address)) {
                        if (installed || token == null) loadUrl(address)
                        else actions.onError("로그인 세션을 열지 못했습니다")
                    }
                }
            }
        },
        update = { view ->
            if (appliedDark != callbacks.darkTheme) {
                appliedDark = callbacks.darkTheme
                view.setBackgroundColor(background)
                if (view.url?.let(page::permits) == true) view.evaluateJavascript(callbacks.themeScript(), null)
            }
            if (token != null && token != requestedToken) {
                requestedToken = token
                CookieManager.getInstance().setCookie(KwanwooApi.BASE_URL, studyAccessCookie(token)) { installed ->
                    if (!released && requestedToken == token) {
                        if (!installed) actions.onSessionError("로그인 세션을 갱신하지 못했습니다")
                        else if (page == EmbeddedPage.GAMES && view.url?.let(page::permits) == true) {
                            view.evaluateJavascript(retryRankingScript, null)
                        }
                    }
                }
            }
        },
        onRelease = { view ->
            released = true
            fullScreen?.dismiss()
            chooser?.onReceiveValue(null)
            chooser = null
            view.closeStudyPage(page == EmbeddedPage.ROOFTOP && view.url?.let(page::permits) == true)
            CookieManager.getInstance().clearStudyCookies()
        },
    )
}

private fun CookieManager.clearStudyCookies() {
    listOf("access_token", "refresh_token", "JSESSIONID").forEach {
        setCookie(KwanwooApi.BASE_URL, expiredStudyCookie(it))
    }
}

@Composable
internal actual fun rememberFileSaver(): (DownloadedStudyFile, (String?) -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Pair<DownloadedStudyFile, (String?) -> Unit>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val (file, completed) = pending ?: return@rememberLauncherForActivityResult
        val uri = result.data?.data
        scope.launch {
            try {
                if (uri != null) withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: error("Missing output stream")
                    output.use { destination -> File(file.localPath.toString()).inputStream().use { it.copyTo(destination) } }
                }
                completed(if (uri != null) "파일을 저장했습니다" else null)
            } catch (exception: Exception) {
                completed(exception.requestError("파일을 저장하지 못했습니다") {})
            } finally {
                file.discard()
                pending = null
            }
        }
    }
    DisposableEffect(Unit) { onDispose { pending?.first?.discard() } }
    return { file, completed ->
        pending = file to completed
        val extension = file.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        runCatching { picker.launch(intent) }.onFailure {
            file.discard()
            pending = null
            completed("파일 저장 화면을 열지 못했습니다")
        }
    }
}
