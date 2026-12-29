package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.todo.TodoSource
import com.kwanwoo.app.ui.LinkedTaskDialog
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.delay

internal sealed interface RoomDialog {
    data object Search : RoomDialog
    data class Reference(val id: String) : RoomDialog
    data class Task(val id: String) : RoomDialog
    data class Photo(val id: String, val index: Int) : RoomDialog
}

// View state belongs to one room. The conversation can stay connected behind a dialog.
internal class ChatRoomState(val list: LazyListState, startMessageId: String?) {
    val search = ChatSearchState()
    var feature by mutableStateOf<RoomFeature?>(null)
    var dialog by mutableStateOf<RoomDialog?>(startMessageId?.let { RoomDialog.Reference(it) })
    var highlightedId by mutableStateOf<String?>(null)
    var unseenMessages by mutableIntStateOf(0)
        private set

    private val atLatest get() = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0

    fun incoming(count: Int) {
        if (atLatest && feature == null) list.requestScrollToItem(0)
        else unseenMessages += count
    }

    fun visibleMessage(latestId: String?): String? {
        if (feature != null || !atLatest) return null
        return when (dialog) {
            is RoomDialog.Photo, is RoomDialog.Reference, RoomDialog.Search -> null
            is RoomDialog.Task, is MessageAction, null -> latestId
        }
    }

    fun markRead(presence: ChatPresence, id: String?) {
        if (id != null) unseenMessages = 0
        presence.markRead(id)
    }
}

@Composable
internal fun rememberRoomPresence(
    state: ChatRoomState,
    session: ChatSession,
    api: KwanwooApi,
    roomId: String,
    foreground: Boolean,
    onUnauthorized: () -> Unit,
): ChatPresence {
    val presence = remember(session, foreground) { ChatPresence() }
    LaunchedEffect(presence) {
        if (foreground) presence.track(api, roomId, onUnauthorized)
    }
    LaunchedEffect(presence, session.retry) {
        if (foreground) session.connect(presence, onUnauthorized, state::incoming)
    }
    LaunchedEffect(presence, state) {
        if (!foreground) return@LaunchedEffect
        snapshotFlow { state.visibleMessage(session.history.ordered.firstOrNull()?.id) }
            .collect { state.markRead(presence, it) }
    }
    return presence
}

@Composable
internal fun ChatRoomDialogs(
    state: ChatRoomState,
    api: KwanwooApi,
    roomId: String,
    history: ChatHistory,
    isAdmin: Boolean,
    onUnauthorized: () -> Unit,
) {
    val close = { state.dialog = null }
    LaunchedEffect(state, state.highlightedId) {
        if (state.highlightedId != null) {
            delay(3_000)
            state.highlightedId = null
        }
    }

    when (val dialog = state.dialog) {
        null -> Unit
        RoomDialog.Search -> ChatSearchDialog(api, roomId, state.search, history.activity, onUnauthorized, close) { id ->
            state.dialog = RoomDialog.Reference(id)
        }
        is RoomDialog.Task -> LinkedTaskDialog(api, TodoSource(roomId = roomId, messageId = dialog.id), onUnauthorized, close)
        is RoomDialog.Photo -> {
            val images = history.messages[dialog.id]?.images.orEmpty()
            if (dialog.index in images.indices) {
                ChatPhotoGallery(ChatPhotoSelection(images, dialog.index), close)
            } else {
                // A remote deletion can invalidate the open gallery.
                LaunchedEffect(dialog) { close() }
            }
        }
        is RoomDialog.Reference -> ReferenceDialog(state, history, dialog.id, onUnauthorized, close)
        is MessageAction -> MessageActionDialog(dialog, history, isAdmin, onUnauthorized, close)
    }
}

@Composable
private fun ReferenceDialog(
    state: ChatRoomState,
    history: ChatHistory,
    id: String,
    onUnauthorized: () -> Unit,
    close: () -> Unit,
) {
    var error by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(history, id) {
        try {
            val index = history.referenceIndex(id)
            if (index >= 0) {
                state.list.requestScrollToItem(index)
                state.highlightedId = id
            }
            close()
        } catch (exception: Exception) {
            error = if (exception is ApiException && exception.statusCode == 404) "원본 메시지를 볼 수 없습니다"
                else exception.requestError("원본 메시지를 불러오지 못했습니다", onUnauthorized)
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("인용한 메시지") },
        text = { Text(error ?: "원본 메시지를 불러오는 중…") },
        confirmButton = { TextButton(onClick = close) { Text("닫기") } },
    )
}
