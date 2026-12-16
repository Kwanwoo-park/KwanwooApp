package com.kwanwoo.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.webkit.PermissionRequest
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.kwanwoo.app.core.network.studyUrl

internal class WebMediaPermissions(private val context: Context, private val allowCamera: Boolean) {
    var ask: ((Array<String>) -> Unit)? = null
    private var awaitingResult = false
    private var pending: PermissionRequest? = null
    private var currentPage: (() -> Boolean)? = null

    private fun permission(resource: String): String? = when (resource) {
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA.takeIf { allowCamera }
        else -> null
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun request(request: PermissionRequest, isCurrentPage: () -> Boolean) {
        val launch = ask
        val permissions = request.resources.mapNotNull(::permission)
        if (launch == null || awaitingResult || !isCurrentPage() || studyUrl(request.origin.toString()) == null ||
            permissions.isEmpty() || permissions.size != request.resources.size) {
            request.deny()
            return
        }
        val missing = permissions.filterNot(::granted)
        if (missing.isEmpty()) {
            request.grant(request.resources)
        } else {
            pending = request
            currentPage = isCurrentPage
            awaitingResult = true
            try {
                launch(missing.toTypedArray())
            } catch (_: IllegalStateException) {
                finish()
            }
        }
    }

    fun finish() {
        pending?.let { request ->
            if (currentPage?.invoke() == true && request.resources.all { permission(it)?.let(::granted) == true }) {
                request.grant(request.resources)
            } else request.deny()
        }
        pending = null
        currentPage = null
        awaitingResult = false
    }

    fun cancel(request: PermissionRequest) {
        if (pending === request) {
            pending = null
            currentPage = null
        }
    }

    fun release() {
        pending?.deny()
        pending = null
        currentPage = null
        awaitingResult = false
        ask = null
    }
}

@Composable
internal fun rememberMediaAccess(allowCamera: Boolean): WebMediaPermissions {
    val context = LocalContext.current
    val permissions = remember(context, allowCamera) { WebMediaPermissions(context, allowCamera) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions.finish() }
    DisposableEffect(permissions, launcher) {
        permissions.ask = { launcher.launch(it) }
        onDispose { permissions.release() }
    }
    return permissions
}

internal fun WebView.closeStudyPage(notifyPage: Boolean) {
    var destroyed = false
    fun close() {
        if (destroyed) return
        destroyed = true
        stopLoading()
        destroy()
    }
    if (notifyPage) {
        evaluateJavascript(dispatchPageHide) { close() }
        Handler(Looper.getMainLooper()).postDelayed({ close() }, 500)
    } else close()
}
