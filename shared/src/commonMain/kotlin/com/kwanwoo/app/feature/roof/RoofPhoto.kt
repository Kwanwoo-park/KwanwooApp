package com.kwanwoo.app.feature.roof

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.DownloadedStudyFile
import com.kwanwoo.app.ui.requestError
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

internal fun roofPhotoFile(jpeg: ByteArray): DownloadedStudyFile {
    val directory = Path(SystemTemporaryDirectory, "roof-${Uuid.random()}")
    val file = DownloadedStudyFile(Path(directory, "rooftop.jpg"), directory, "rooftop.jpg")
    try {
        SystemFileSystem.createDirectories(directory)
        SystemFileSystem.sink(file.localPath).buffered().use { it.write(jpeg) }
        return file
    } catch (e: Exception) {
        file.discard()
        throw e
    }
}

@Composable
internal fun RoofPhotoPreview(
    image: ImageBitmap,
    save: (DownloadedStudyFile, (String?) -> Unit) -> Unit,
    attach: suspend (String) -> String?,
    unauthorized: () -> Unit,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun export(toDraft: Boolean) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            var pending: DownloadedStudyFile? = null
            var handedToPicker = false
            try {
                if (toDraft) {
                    val encoded = withContext(Dispatchers.Default) { Base64.encode(image.jpeg()) }
                    message = attach(encoded)
                    if (message == null) close()
                } else {
                    withContext(Dispatchers.Default) { pending = roofPhotoFile(image.jpeg()) }
                    save(checkNotNull(pending)) { result ->
                        message = result
                        busy = false
                    }
                    handedToPicker = true
                    pending = null // The system picker owns cleanup from here.
                }
            } catch (e: Exception) {
                message = e.requestError("단체 사진을 처리하지 못했습니다.", unauthorized)
            } finally {
                pending?.discard()
                if (!handedToPicker) busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("옥상 단체 사진") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(image, "단체 사진 미리보기", Modifier.fillMaxWidth().heightIn(max = 320.dp))
                Text("지도에 보이는 이름도 사진에 포함됩니다. 공유하기 전에 함께 찍힌 분들의 동의를 확인해 주세요.")
                OutlinedButton({ export(false) }, enabled = !busy) { Text("사진 저장") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it) }
            }
        },
        dismissButton = { TextButton(close, enabled = !busy) { Text("닫기") } },
        confirmButton = { Button({ export(true) }, enabled = !busy) { Text("초안에 첨부") } },
    )
}
