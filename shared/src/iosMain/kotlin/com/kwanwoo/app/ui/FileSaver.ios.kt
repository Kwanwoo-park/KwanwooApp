package com.kwanwoo.app.ui

import androidx.compose.runtime.*
import com.kwanwoo.app.data.DownloadedStudyFile
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.popoverPresentationController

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
