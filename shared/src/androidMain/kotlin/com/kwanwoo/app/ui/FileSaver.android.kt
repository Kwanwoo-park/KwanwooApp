package com.kwanwoo.app.ui

import androidx.compose.runtime.*
import com.kwanwoo.app.data.DownloadedStudyFile
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
