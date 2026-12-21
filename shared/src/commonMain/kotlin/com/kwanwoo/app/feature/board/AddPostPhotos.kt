package com.kwanwoo.app.feature.board

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.storage.MAX_ATTACHMENTS
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.rememberPhotoPicker
import com.kwanwoo.app.design.AttachmentPreviews
import com.kwanwoo.app.ui.model.Post
import kotlinx.coroutines.launch

@Composable
internal fun AddPostPhotos(
    post: Post,
    moderating: Boolean,
    upload: suspend (List<PhotoAttachment>) -> String?,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val photos = remember(post.id) { mutableStateListOf<PhotoAttachment>() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val pick = rememberPhotoPicker(MAX_ATTACHMENTS - photos.size) { selection ->
        val remaining = if (busy) 0 else MAX_ATTACHMENTS - photos.size
        photos.addAll(selection.photos.take(remaining))
        selection.photos.drop(remaining).forEach(PhotoAttachment::discard)
        error = selection.error
    }
    DisposableEffect(photos) { onDispose { photos.forEach(PhotoAttachment::discard) } }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (moderating) "관리자 · ${post.author}님의 글에 사진 추가" else "사진 추가") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("기존 사진 ${post.images.size}장은 유지됩니다. 추가한 사진은 개별 삭제할 수 없어요.")
                OutlinedButton(pick, enabled = !busy && photos.size < MAX_ATTACHMENTS) {
                    Text("사진 선택 (${photos.size}/$MAX_ATTACHMENTS)")
                }
                AttachmentPreviews(photos, !busy) { if (photos.remove(it)) it.discard() }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(close, enabled = !busy) { Text("취소") } },
        confirmButton = {
            TextButton(enabled = photos.isNotEmpty() && !busy, onClick = {
                if (!busy) {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            error = upload(photos.toList())
                            if (error == null) close()
                        } finally { busy = false }
                    }
                }
            }) { Text("추가하기") }
        },
    )
}
