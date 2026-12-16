package com.kwanwoo.app.core.storage

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.kwanwoo.app.core.network.ApiException
import kotlinx.coroutines.launch
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.io.files.Path

@Composable
internal actual fun rememberPhotoPicker(remaining: Int, directory: Path?, onSelection: (PhotoSelection) -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val limit by rememberUpdatedState(remaining)
    val target by rememberUpdatedState(directory)
    val complete by rememberUpdatedState(onSelection)
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) scope.launch {
            val selection = collectPhotos(files, limit) { uri ->
                val stream = context.contentResolver.openInputStream(uri) ?: throw ApiException("사진 파일을 열지 못했습니다")
                stream.asSource().buffered().use { cachePhoto(it, target ?: Path(context.cacheDir.path)) }
            }
            complete(selection)
        }
    }
    return { launcher.launch(arrayOf("image/jpeg", "image/png", "image/gif")) }
}
