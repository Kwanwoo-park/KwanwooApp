package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.editorDraftKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class ChatInput(val text: String = "", val replyId: String? = null, val pending: ChatTextDraft? = null)

internal class ChatComposer(private val store: EditorDraftStore, memberId: Long, roomId: String) {
    val attachments = ChatPhotoDraft(store, memberId, roomId)
    private val key = editorDraftKey(memberId, "chat:$roomId")
    var value by mutableStateOf(store.read(key)?.let { runCatching { Json.decodeFromString<ChatInput>(it) }.getOrNull() } ?: ChatInput())
        private set

    fun update(input: ChatInput) {
        value = input
        store.write(key, if (input == ChatInput()) null else Json.encodeToString(input))
    }

    fun confirm(id: String): Boolean {
        val pending = value.pending ?: return false
        if (pending.request.id != id) return false
        val unchanged = value.text.trim() == pending.original && value.replyId == pending.request.replyToId
        update(if (unchanged) ChatInput() else value.copy(pending = null))
        return true
    }
}
