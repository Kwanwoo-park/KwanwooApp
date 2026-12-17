package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.kwanwoo.app.core.network.requestLimitError
import com.kwanwoo.app.core.network.studyAccessCookie
import com.kwanwoo.app.core.network.studyHost
import com.kwanwoo.app.data.DownloadedStudyFile
import com.kwanwoo.app.data.EmbeddedPage
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreGraphics.CGRectMake
import platform.Foundation.HTTPMethod
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSSelectorFromString
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.UIKit.popoverPresentationController
import platform.WebKit.WKAudiovisualMediaTypeNone
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKMediaCaptureType
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationResponse
import platform.WebKit.WKNavigationResponsePolicy
import platform.WebKit.WKNavigationTypeLinkActivated
import platform.WebKit.WKPermissionDecision
import platform.WebKit.WKSecurityOrigin
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun EmbeddedStudyContent(
    page: EmbeddedPage, address: String, token: String?, callbacks: SiteCallbacks, modifier: Modifier,
) {
    val actions by rememberUpdatedState(callbacks)
    var appliedDark by remember { mutableStateOf(callbacks.darkTheme) }
    val delegate = remember(page, address) { StudyNavigationDelegate(page) { actions } }
    var requestedToken by remember { mutableStateOf(token) }
    UIKitView(
        modifier = modifier,
        factory = {
            val configuration = WKWebViewConfiguration().apply {
                if (page == EmbeddedPage.ROOFTOP || page == EmbeddedPage.RECOMMENDATION) {
                    allowsInlineMediaPlayback = true
                    mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone
                }
                if ((page == EmbeddedPage.RECOMMENDATION || page == EmbeddedPage.ADMIN) &&
                    preferences.respondsToSelector(NSSelectorFromString("setElementFullscreenEnabled:"))
                ) {
                    preferences.elementFullscreenEnabled = true
                }
                websiteDataStore = if (page == EmbeddedPage.GAMES && token == null) {
                    WKWebsiteDataStore.defaultDataStore()
                } else WKWebsiteDataStore.nonPersistentDataStore()
            }
            WKWebView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = configuration).apply {
                opaque = false
                backgroundColor = UIColor.clearColor
                navigationDelegate = delegate
                UIDelegate = delegate
                val url = NSURL.URLWithString(address)
                if (url != null && page.permits(address)) {
                    if (token == null) loadRequest(NSURLRequest.requestWithURL(url))
                    else setAccessCookie(url, token) { installed ->
                        if (navigationDelegate != null) {
                            if (installed) loadRequest(NSURLRequest.requestWithURL(url))
                            else actions.onError("로그인 세션을 열지 못했습니다")
                        }
                    }
                }
            }
        },
        update = { view ->
            if (appliedDark != callbacks.darkTheme) {
                appliedDark = callbacks.darkTheme
                if (view.URL?.absoluteString?.let(page::permits) == true) {
                    view.evaluateJavaScript(callbacks.themeScript(), completionHandler = null)
                }
            }
            if (token != null && token != requestedToken) {
                requestedToken = token
                val url = NSURL.URLWithString(address)
                if (url != null) view.setAccessCookie(url, token) { installed ->
                    if (view.navigationDelegate != null && requestedToken == token) {
                        if (!installed) actions.onSessionError("로그인 세션을 갱신하지 못했습니다")
                        else if (page == EmbeddedPage.GAMES && view.URL?.absoluteString?.let(page::permits) == true) {
                            view.evaluateJavaScript(retryRankingScript, completionHandler = null)
                        }
                    }
                }
            }
        },
        onRelease = {
            if (page == EmbeddedPage.ROOFTOP && it.URL?.absoluteString?.let(page::permits) == true) {
                it.evaluateJavaScript(dispatchPageHide, completionHandler = null)
            }
            it.stopLoading()
            it.navigationDelegate = null
            it.UIDelegate = null
        },
    )
}

@OptIn(ExperimentalForeignApi::class)
private fun WKWebView.setAccessCookie(url: NSURL, token: String, completed: (Boolean) -> Unit) {
    val cookie = NSHTTPCookie.cookiesWithResponseHeaderFields(mapOf("Set-Cookie" to studyAccessCookie(token)), url)
        .filterIsInstance<NSHTTPCookie>().singleOrNull()
    if (cookie == null) completed(false)
    else configuration.websiteDataStore.httpCookieStore.setCookie(cookie) { completed(true) }
}

@OptIn(ExperimentalForeignApi::class)
private class StudyNavigationDelegate(
    private val page: EmbeddedPage,
    private val actions: () -> SiteCallbacks,
) : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol {
    private var rooftopDocument = false

    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView, decidePolicyForNavigationResponse: WKNavigationResponse,
        decisionHandler: (WKNavigationResponsePolicy) -> Unit,
    ) {
        if (decidePolicyForNavigationResponse.forMainFrame) {
            val response = decidePolicyForNavigationResponse.response as? NSHTTPURLResponse
            rooftopDocument = page == EmbeddedPage.ROOFTOP && response != null && response.statusCode in 200L..299L &&
                response.URL?.absoluteString?.let(page::permits) == true
            if (response != null) {
                val limit = requestLimitError(response.statusCode.toInt(), response.valueForHTTPHeaderField("Retry-After"))
                if (limit != null) {
                    decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyCancel)
                    actions().onLimited(limit)
                    return
                }
            }
        }
        decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
    }

    override fun webView(
        webView: WKWebView, requestMediaCapturePermissionForOrigin: WKSecurityOrigin,
        initiatedByFrame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: (WKPermissionDecision) -> Unit,
    ) {
        val origin = requestMediaCapturePermissionForOrigin
        val allowed = rooftopDocument && type == WKMediaCaptureType.WKMediaCaptureTypeMicrophone &&
            initiatedByFrame.mainFrame && origin.protocol == "https" && origin.host == studyHost && origin.port in listOf(0L, 443L) &&
            webView.URL?.absoluteString?.let(page::permits) == true
        decisionHandler(if (allowed) WKPermissionDecision.WKPermissionDecisionPrompt else WKPermissionDecision.WKPermissionDecisionDeny)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
        val request = decidePolicyForNavigationAction
        val url = request.request.URL?.absoluteString
        val isSubframe = request.targetFrame?.mainFrame == false
        val clicked = request.navigationType == WKNavigationTypeLinkActivated
        val destination = if (isSubframe) url else url?.let(::upgradeStudyUrl)
        val allowed = isSubframe || (destination != null && actions().permitsPage(page, destination, clicked))
        val upgrade = destination != url
        val useCurrentRequest = allowed && request.targetFrame != null && !upgrade
        decisionHandler(if (useCurrentRequest) WKNavigationActionPolicy.WKNavigationActionPolicyAllow else WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        if (allowed && upgrade && destination != null) {
            if (request.request.HTTPMethod == "GET") {
                NSURL.URLWithString(destination)?.let { webView.loadRequest(NSURLRequest.requestWithURL(it)) }
            } else actions().onError("보안 연결에서 요청을 다시 진행해 주세요")
        } else if (allowed && request.targetFrame == null && clicked) webView.loadRequest(request.request)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) {
        rooftopDocument = false
        actions().onLoading(true)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        if (webView.URL?.absoluteString?.let(page::permits) == true) {
            webView.evaluateJavaScript(actions().themeScript(), completionHandler = null)
            if (page == EmbeddedPage.PORTFOLIO) webView.evaluateJavaScript(savePdfScript, completionHandler = null)
        }
        actions().onLoading(false)
    }

    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
        if (withError.code != -999L) actions().onError("페이지를 열지 못했습니다")
    }

    override fun webView(webView: WKWebView, runJavaScriptAlertPanelWithMessage: String, initiatedByFrame: WKFrameInfo, completionHandler: () -> Unit) =
        show(initiatedByFrame, SitePrompt(runJavaScriptAlertPanelWithMessage, { completionHandler() }, completionHandler))

    override fun webView(webView: WKWebView, runJavaScriptConfirmPanelWithMessage: String, initiatedByFrame: WKFrameInfo, completionHandler: (Boolean) -> Unit) =
        show(initiatedByFrame, SitePrompt(runJavaScriptConfirmPanelWithMessage, { completionHandler(true) }, { completionHandler(false) }, canCancel = true))

    override fun webView(webView: WKWebView, runJavaScriptTextInputPanelWithPrompt: String, defaultText: String?, initiatedByFrame: WKFrameInfo, completionHandler: (String?) -> Unit) =
        show(initiatedByFrame, SitePrompt(runJavaScriptTextInputPanelWithPrompt, completionHandler, { completionHandler(null) }, defaultText.orEmpty(), true))

    private fun show(frame: WKFrameInfo, prompt: SitePrompt) {
        if (frame.mainFrame && frame.request.URL?.absoluteString?.let(page::permits) == true) actions().onPrompt(prompt)
        else prompt.cancel()
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberFileSaver(): (DownloadedStudyFile, (String?) -> Unit) -> Unit = remember {
    { file, completed ->
        var presenter = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (presenter?.presentedViewController != null) presenter = presenter.presentedViewController
        if (presenter == null) {
            file.discard()
            completed("파일을 공유할 수 없습니다")
        } else {
            val share = UIActivityViewController(listOf(NSURL.fileURLWithPath(file.localPath.toString())), applicationActivities = null)
            share.popoverPresentationController?.let {
                it.sourceView = presenter.view
                it.sourceRect = presenter.view.bounds
            }
            share.completionWithItemsHandler = { _, done, _, error ->
                file.discard()
                completed(if (error != null) "파일을 저장하지 못했습니다" else if (done) "파일을 공유했습니다" else null)
            }
            presenter.presentViewController(share, animated = true, completion = null)
        }
    }
}
