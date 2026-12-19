package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.popoverPresentationController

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
