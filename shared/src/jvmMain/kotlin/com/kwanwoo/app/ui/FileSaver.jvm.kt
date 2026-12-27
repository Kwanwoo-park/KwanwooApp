package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.kwanwoo.app.LocalWindowsFrame
import com.kwanwoo.app.data.DownloadedStudyFile
import com.kwanwoo.app.data.safeDownloadName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal fun Frame.chooseFiles(title: String, multiple: Boolean = false): List<File> {
    val dialog = FileDialog(this, title, FileDialog.LOAD)
    try {
        dialog.isMultipleMode = multiple
        dialog.isVisible = true
        return dialog.files.toList()
    } finally {
        dialog.dispose()
    }
}

internal fun Frame.saveDestination(name: String): File? {
    val dialog = FileDialog(this, "다른 이름으로 저장", FileDialog.SAVE)
    try {
        dialog.file = safeDownloadName(name, "download").replace(Regex("""[<>:"|?*]"""), "_")
        dialog.isVisible = true
        return dialog.files.singleOrNull()
    } finally {
        dialog.dispose()
    }
}

// Replace an existing file only after the entire download has succeeded.
internal suspend fun File.saveDownload(write: suspend (File) -> Unit) {
    val temp = withContext(Dispatchers.IO) { File.createTempFile("kwanwoo-", ".part", absoluteFile.parentFile) }
    try {
        write(temp)
        withContext(Dispatchers.IO) { Files.move(temp.toPath(), toPath(), REPLACE_EXISTING) }
    } finally {
        temp.delete()
    }
}

@Composable
internal actual fun rememberFileSaver(): (DownloadedStudyFile, (String?) -> Unit) -> Unit {
    val owner = LocalWindowsFrame.current
    val scope = rememberCoroutineScope()
    return { file, completed ->
        scope.launch {
            try {
                val target = owner.saveDestination(file.name)
                target?.saveDownload { temp ->
                    withContext(Dispatchers.IO) { File(file.localPath.toString()).copyTo(temp, overwrite = true) }
                }
                completed(if (target != null) "파일을 저장했습니다" else null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                completed("파일을 저장하지 못했습니다")
            } finally {
                file.discard()
            }
        }
    }
}
