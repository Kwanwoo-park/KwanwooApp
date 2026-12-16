package com.kwanwoo.app.feature.board

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.data.BoardPreview
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.feature.chat.shareBoard
import com.kwanwoo.app.feature.chat.sharedPreviews
import com.kwanwoo.app.ui.model.ChatMessage
import com.kwanwoo.app.ui.requestError
import kotlin.uuid.Uuid
import kotlinx.coroutines.launch

@Composable
internal fun ShareBoardDialog(
    api: KwanwooApi, boardId: Long, onUnauthorized: () -> Unit, onClose: () -> Unit, onOpen: (RemoteChatRoom) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var rooms by remember { mutableStateOf<List<RemoteChatRoom>?>(null) }
    var selected by remember { mutableStateOf<RemoteChatRoom?>(null) }
    val messageId = remember(boardId, selected?.roomId) { Uuid.random().toString() }
    var busy by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api) {
        try {
            rooms = api.loadChatRooms()
        } catch (exception: Exception) {
            error = exception.requestError("채팅방을 불러오지 못했습니다.", onUnauthorized)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("채팅으로 공유") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    sent -> Text("${selected?.shareName} 채팅방에 공유했습니다.")
                    rooms == null && error == null -> Text("채팅방을 불러오는 중입니다.")
                    rooms?.isEmpty() == true -> Text("참여 중인 채팅방이 없습니다.")
                    rooms != null -> LazyColumn(Modifier.heightIn(max = 280.dp).selectableGroup()) {
                        items(rooms.orEmpty(), key = { it.roomId }) { room ->
                            val checked = room.roomId == selected?.roomId
                            Row(
                                Modifier.fillMaxWidth().selectable(checked, enabled = !busy, role = Role.RadioButton) {
                                    selected = room
                                    error = null
                                }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RadioButton(selected = checked, onClick = null)
                                Text(room.shareName)
                            }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            val room = selected
            if (sent && room != null) {
                TextButton(onClick = { onOpen(room) }) { Text("채팅방 열기") }
            } else {
                TextButton(enabled = room != null && !busy, onClick = {
                    if (room == null || busy) return@TextButton
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            api.shareBoard(boardId, room.roomId, messageId)
                            sent = true
                        } catch (exception: Exception) {
                            error = exception.requestError("게시글을 공유하지 못했습니다. 다시 시도해 주세요.", onUnauthorized)
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (busy) "공유하는 중…" else "공유하기") }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("닫기") } },
    )
}

@Composable
internal fun rememberBoardPreviews(
    api: KwanwooApi, roomId: String, messages: Map<String, ChatMessage>, active: Boolean, onUnauthorized: () -> Unit,
): Map<Long, BoardPreview?> {
    val previews = remember(roomId, active) { mutableStateMapOf<Long, BoardPreview?>() }
    LaunchedEffect(api, roomId, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow { messages.values.mapNotNull { it.sharedBoardId }.toSet() }.collect { ids ->
            for (batch in ids.filterNot(previews::containsKey).chunked(100)) {
                try {
                    val visible = api.sharedPreviews(batch).associateBy { it.boardId }
                    for (id in batch) previews[id] = visible[id]
                } catch (exception: Exception) {
                    // The original still checks access when a temporary failure prevents loading its preview.
                    exception.requestError("미리보기를 불러오지 못했습니다.", onUnauthorized)
                }
            }
        }
    }
    return previews
}

@Composable
internal fun SharedBoardCard(boardId: Long, previews: Map<Long, BoardPreview?>, onOpen: (Long) -> Unit) {
    val post = previews[boardId]
    if (post == null && previews.containsKey(boardId)) {
        Text("삭제되었거나 열람 권한이 없는 게시글입니다.", style = MaterialTheme.typography.bodySmall)
        return
    }
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "게시글 원문 보기") { onOpen(boardId) }.padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        post?.thumbnailUrl?.let { thumbnail ->
            AsyncImage(thumbnail.absoluteServerUrl(), null, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)),
                contentScale = ContentScale.Crop)
        }
        Column {
            Text(post?.let { "${it.author}님의 게시글" } ?: "공유한 게시글", style = MaterialTheme.typography.titleSmall)
            if (!post?.content.isNullOrBlank()) Text(post.content, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("원문 보기 ›", style = MaterialTheme.typography.labelMedium)
        }
    }
}
