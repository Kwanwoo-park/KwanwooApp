@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)
package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.*
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.coroutines.*
import kotlinx.io.*
import kotlinx.io.files.*
import platform.Foundation.NSURL
import platform.UIKit.*
import platform.UniformTypeIdentifiers.UTTypeData
import platform.darwin.NSObject
import kotlin.uuid.Uuid

internal actual val chatPlatform = "IOS"
internal actual val chatOS get() = UIDevice.currentDevice.systemVersion

private class DocumentDelegate(val selected: (NSURL?) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        selected(didPickDocumentsAtURLs.firstOrNull() as? NSURL)
    }
    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { selected(null) }
}

@Composable internal actual fun rememberTransfers(
    upload: suspend (String, Long, Source) -> Unit,
    download: suspend (RoomFile, Sink) -> Unit,
    failure: (String) -> Unit,
): Transfers {
    val host = LocalUIViewController.current
    val scope = rememberCoroutineScope()
    val send by rememberUpdatedState(upload)
    var exported by remember { mutableStateOf<Path?>(null) }
    fun cleanup() {
        exported?.let { path ->
            runCatching { SystemFileSystem.delete(path, mustExist = false) }
            path.parent?.let { runCatching { SystemFileSystem.delete(it, mustExist = false) } }
        }
        exported = null
    }
    DisposableEffect(Unit) { onDispose { cleanup() } }
    val delegate = remember(scope) {
        DocumentDelegate { url ->
            if (exported != null) cleanup()
            else if (url != null) scope.launch {
                val access = url.startAccessingSecurityScopedResource()
                try {
                    val path = Path(requireNotNull(url.path))
                    val length = requireNotNull(SystemFileSystem.metadataOrNull(path)).size
                    SystemFileSystem.source(path).buffered().use { send(path.name, length, it) }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failure("파일을 전송하지 못했습니다. 형식과 크기를 확인하세요.") }
                finally { if (access) url.stopAccessingSecurityScopedResource() }
            }
        }
    }
    fun present(picker: UIDocumentPickerViewController) {
        picker.delegate = delegate
        host.presentViewController(picker, animated = true, completion = null)
    }
    return Transfers({
        present(UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeData), asCopy = false))
    }, { item ->
        scope.launch {
            try {
                val folder = Path(SystemTemporaryDirectory, Uuid.random().toString())
                SystemFileSystem.createDirectories(folder)
                require(!item.name.contains('/') && !item.name.startsWith('.'))
                val target = Path(folder, item.name)
                exported = target
                SystemFileSystem.sink(target).buffered().use { download(item, it) }
                present(UIDocumentPickerViewController(forExportingURLs = listOf(NSURL.fileURLWithPath(target.toString())), asCopy = true))
            } catch (e: CancellationException) { cleanup(); throw e }
            catch (_: Exception) { cleanup(); failure("파일을 저장하지 못했습니다. 만료 여부와 연결을 확인하세요.") }
        }
    })
}

@Composable internal actual fun ApplyChatBadge(count: Int?) {
    LaunchedEffect(count) {
        if (count != null) UIApplication.sharedApplication.applicationIconBadgeNumber = count.coerceAtLeast(0).toLong()
    }
}
