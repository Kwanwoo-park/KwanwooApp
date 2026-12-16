package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.isLocalizedDenial
import com.kwanwoo.app.core.network.requestLimitError
import com.kwanwoo.app.core.network.studyAccessCookie
import com.kwanwoo.app.core.network.studyHost
import com.kwanwoo.app.ui.dispatchPageHide
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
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
import platform.WebKit.WKPermissionDecision
import platform.WebKit.WKSecurityOrigin
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun CallWebContent(
    url: String, token: String, modifier: Modifier, onReady: () -> Unit, onError: (ApiException) -> Unit,
    keepGameSession: Boolean,
) {
    val ready by rememberUpdatedState(onReady)
    val failed by rememberUpdatedState(onError)
    val delegate = remember(url) { VoicePageDelegate(url, { ready() }, { failed(it) }) }
    UIKitView(
        modifier = modifier,
        factory = {
            val configuration = WKWebViewConfiguration().apply {
                websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
                allowsInlineMediaPlayback = true
                mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone
            }
            WKWebView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = configuration).apply {
                navigationDelegate = delegate
                UIDelegate = delegate
                val address = NSURL.URLWithString(url)
                val cookie = address?.let {
                    NSHTTPCookie.cookiesWithResponseHeaderFields(mapOf("Set-Cookie" to studyAccessCookie(token)), it)
                        .filterIsInstance<NSHTTPCookie>().singleOrNull()
                }
                if (cookie != null) {
                    configuration.websiteDataStore.httpCookieStore.setCookie(cookie) {
                        if (navigationDelegate != null) loadRequest(NSURLRequest.requestWithURL(address))
                    }
                } else failed(ApiException("통화 인증을 준비하지 못했습니다"))
            }
        },
        onRelease = { view ->
            if (isVoicePage(view.URL?.absoluteString, url)) view.evaluateJavaScript(dispatchPageHide, completionHandler = null)
            view.stopLoading()
            view.navigationDelegate = null
            view.UIDelegate = null
        },
    )
}

@OptIn(ExperimentalForeignApi::class)
private class VoicePageDelegate(
    private val intendedUrl: String, private val ready: () -> Unit, private val failed: (ApiException) -> Unit,
) : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol {
    private var showsDenialPage = false

    override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
        val target = decidePolicyForNavigationAction.request.URL?.absoluteString
        val allowed = isVoicePage(target, intendedUrl)
        decisionHandler(if (allowed) WKNavigationActionPolicy.WKNavigationActionPolicyAllow else WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        if (!allowed && decidePolicyForNavigationAction.targetFrame?.mainFrame == true) failed(ApiException("채팅방 인증을 갱신해 주세요"))
    }

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationResponse: WKNavigationResponse,
        decisionHandler: (WKNavigationResponsePolicy) -> Unit,
    ) {
        if (decidePolicyForNavigationResponse.forMainFrame) {
            val response = decidePolicyForNavigationResponse.response as? NSHTTPURLResponse
            val language = response?.valueForHTTPHeaderField("Content-Language")
            showsDenialPage = response != null && isVoicePage(response.URL?.absoluteString, intendedUrl) &&
                isLocalizedDenial(response.statusCode.toInt(), response.MIMEType, language)
            if (response != null && response.statusCode >= 400 && !showsDenialPage) {
                decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyCancel)
                failed(requestLimitError(response.statusCode.toInt(), response.valueForHTTPHeaderField("Retry-After"))
                    ?: ApiException("통화 서버에 연결하지 못했습니다"))
                return
            }
        }
        decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
    }

    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        if (isVoicePage(webView.URL?.absoluteString, intendedUrl)) {
            if (!showsDenialPage) webView.evaluateJavaScript(voicePageStyle, completionHandler = null)
            ready()
        }
    }

    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
        if (withError.code != -999L) failed(ApiException("통화 화면을 불러오지 못했습니다"))
    }

    override fun webView(
        webView: WKWebView, requestMediaCapturePermissionForOrigin: WKSecurityOrigin,
        initiatedByFrame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: (WKPermissionDecision) -> Unit,
    ) {
        val origin = requestMediaCapturePermissionForOrigin
        val callMedia = type in setOf(
            WKMediaCaptureType.WKMediaCaptureTypeCamera,
            WKMediaCaptureType.WKMediaCaptureTypeMicrophone,
            WKMediaCaptureType.WKMediaCaptureTypeCameraAndMicrophone,
        )
        val allowed = !showsDenialPage && initiatedByFrame.mainFrame && callMedia &&
            origin.protocol == "https" && origin.host == studyHost && origin.port in listOf(0L, 443L) &&
            isVoicePage(webView.URL?.absoluteString, intendedUrl)
        decisionHandler(if (allowed) WKPermissionDecision.WKPermissionDecisionPrompt else WKPermissionDecision.WKPermissionDecisionDeny)
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberShareLink(): (String) -> Unit = remember {
    { link ->
        var presenter = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (presenter?.presentedViewController != null) presenter = presenter.presentedViewController
        presenter?.let { controller ->
            val share = UIActivityViewController(listOf(link), applicationActivities = null)
            share.popoverPresentationController?.let {
                it.sourceView = controller.view
                it.sourceRect = controller.view.bounds
            }
            controller.presentViewController(share, animated = true, completion = null)
        }
    }
}
