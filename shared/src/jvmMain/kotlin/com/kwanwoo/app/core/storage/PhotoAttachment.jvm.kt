package com.kwanwoo.app.core.storage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.kwanwoo.app.LocalWindowsFrame
import com.kwanwoo.app.data.windowsDirectory
import com.kwanwoo.app.ui.chooseFiles
import kotlinx.coroutines.launch
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.io.files.Path

@Composable
internal actual fun rememberPhotoPicker(remaining: Int, directory: Path?, onSelection: (PhotoSelection) -> Unit): () -> Unit {
    val owner = LocalWindowsFrame.current
    val scope = rememberCoroutineScope()
    return {
        val files = owner.chooseFiles("사진 선택 · JPEG, PNG, GIF", multiple = remaining > 1)
        if (files.isNotEmpty()) scope.launch {
            val folder = directory ?: Path(windowsDirectory.resolve("cache").toString())
            onSelection(collectPhotos(files, remaining) { file ->
                file.inputStream().asSource().buffered().use { cachePhoto(it, folder) }
            })
        }
    }
}
