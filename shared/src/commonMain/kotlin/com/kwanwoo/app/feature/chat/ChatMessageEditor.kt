package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.storage.MAX_ATTACHMENTS
import com.kwanwoo.app.design.AttachmentPreviews
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.ui.desktopSubmit
import com.kwanwoo.app.ui.model.ChatMessage
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

@Composable
internal fun MessageInput(
    session: ChatSession,
    pickPhotos: () -> Unit,
    onSend: () -> Unit,
) {
    val composer = session.composer
    val replyTargetId = composer.value.replyId
    val replyTarget = replyTargetId?.let(session.history.messages::get)?.takeUnless { it.deleted }
    val photos = session.photos
    val sending = session.sending
    session.actionError?.let {
        Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
    }
    if (replyTargetId != null && photos.isEmpty()) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(replyTarget?.let { "${it.sender}님에게 답장" } ?: "이전 메시지에 답장", style = MaterialTheme.typography.labelMedium)
                    Text(replyTarget?.body.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(enabled = !sending, onClick = { composer.replyTo(null) }) { Text("취소") }
            }
        }
    }
    if (photos.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            AttachmentPreviews(photos, !sending && !session.uploaded, composer.attachments::remove)
            if (session.uploaded) TextButton(enabled = !sending, onClick = session::clearPhotos) { Text("첨부 취소") }
        }
    }
    HorizontalDivider()
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(enabled = !sending && !session.uploaded && photos.size < MAX_ATTACHMENTS, onClick = pickPhotos) {
            Icon(Icons.Outlined.AddPhotoAlternate, "사진 첨부")
        }
        OutlinedTextField(
            value = composer.value.text,
            onValueChange = { if (it.length <= 255) composer.update(composer.value.copy(text = it)) },
            enabled = !sending && photos.isEmpty(),
            modifier = Modifier.weight(1f).desktopSubmit(session.canSend, onSend),
            placeholder = { Text(if (photos.isEmpty()) "보낼 메시지를 입력하세요." else "사진 ${photos.size}장") },
            maxLines = 4,
            shape = RoundedCornerShape(6.dp),
        )
        Button(enabled = session.canSend, onClick = onSend, shape = RoundedCornerShape(6.dp)) {
            Text(if (sending) "전송 중" else if (session.queuing) "전송 대기" else "전송")
        }
    }
}

internal sealed interface MessageAction : RoomDialog {
    val message: ChatMessage
    class Edit(override val message: ChatMessage) : MessageAction
    class Delete(override val message: ChatMessage, val forEveryone: Boolean) : MessageAction
}

@Composable
internal fun MessageActionDialog(
    action: MessageAction,
    history: ChatHistory,
    isAdmin: Boolean,
    onUnauthorized: () -> Unit,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var content by remember(action) { mutableStateOf(action.message.body) }
    var saving by remember(action) { mutableStateOf(false) }
    var error by remember(action) { mutableStateOf<String?>(null) }
    val editing = action is MessageAction.Edit
    val title = when (action) {
        is MessageAction.Edit -> "메시지 수정"
        is MessageAction.Delete -> if (action.forEveryone) "모두에게서 삭제할까요?" else "내 대화에서 숨길까요?"
    }

    fun submit() {
        if (saving) return
        saving = true
        error = null
        scope.launch {
            try {
                when (action) {
                    is MessageAction.Edit -> history.edit(action.message.id, content, isAdmin)
                    is MessageAction.Delete -> history.delete(action.message.id, action.forEveryone, isAdmin)
                }
                close()
            } catch (exception: Exception) {
                val fallback = if (editing) "메시지를 수정하지 못했습니다" else "메시지를 삭제하지 못했습니다"
                error = exception.requestError(fallback, onUnauthorized)
            } finally {
                saving = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text(title) },
        text = if (editing || error != null) ({
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editing) OutlinedTextField(content, { if (it.length <= 255) content = it }, enabled = !saving)
                FeatureError(error)
            }
        }) else null,
        dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("취소") } },
        confirmButton = {
            TextButton(enabled = !saving && (!editing || content.isNotBlank()), onClick = ::submit) {
                Text(if (editing) "저장" else "삭제")
            }
        },
    )
}
