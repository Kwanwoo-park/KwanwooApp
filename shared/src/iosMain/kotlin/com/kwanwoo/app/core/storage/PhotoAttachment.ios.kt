@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.kwanwoo.app.core.storage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import com.kwanwoo.app.core.network.ApiException
import kotlinx.coroutines.launch
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import platform.Foundation.NSURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeGIF
import platform.UniformTypeIdentifiers.UTTypeJPEG
import platform.UniformTypeIdentifiers.UTTypePNG
import platform.darwin.NSObject

@Composable
internal actual fun rememberPhotoPicker(remaining: Int, directory: Path?, onSelection: (PhotoSelection) -> Unit): () -> Unit {
    val controller = LocalUIViewController.current
    val scope = rememberCoroutineScope()
    val limit by rememberUpdatedState(remaining)
    val target by rememberUpdatedState(directory)
    val complete by rememberUpdatedState(onSelection)
    val delegate = remember(scope) {
        PhotoPickerDelegate { files ->
            scope.launch {
                val selection = collectPhotos(files, limit) { url ->
                    val path = url.path ?: throw ApiException("사진 파일을 열지 못했습니다")
                    val access = url.startAccessingSecurityScopedResource()
                    try {
                        SystemFileSystem.source(Path(path)).buffered().use { cachePhoto(it, target ?: SystemTemporaryDirectory) }
                    } finally {
                        if (access) url.stopAccessingSecurityScopedResource()
                    }
                }
                complete(selection)
            }
        }
    }
    return {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeJPEG, UTTypePNG, UTTypeGIF), asCopy = true)
        picker.allowsMultipleSelection = true
        picker.delegate = delegate
        controller.presentViewController(picker, animated = true, completion = null)
    }
}

private class PhotoPickerDelegate(private val onSelection: (List<NSURL>) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        onSelection(didPickDocumentsAtURLs.filterIsInstance<NSURL>())
    }
}
