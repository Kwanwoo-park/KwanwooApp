package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.editorDraftKey
import com.kwanwoo.app.core.storage.readDraft
import com.kwanwoo.app.core.storage.uploadChatPhotos
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.SendChatMessageRequest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class ChatInput(val text: String = "", val replyId: String? = null, val pending: ChatTextDraft? = null)

internal class ChatComposer(private val store: EditorDraftStore, memberId: Long, val roomId: String) {
    val attachments = ChatPhotoDraft(store, memberId, roomId)
    private val key = editorDraftKey(memberId, "chat:$roomId")
    var value by mutableStateOf(store.readDraft<ChatInput>(key) ?: ChatInput())
        private set

    fun update(input: ChatInput) {
        value = input
        store.write(key, if (input == ChatInput()) null else Json.encodeToString(input))
    }

    fun replyTo(id: String?) = update(value.copy(replyId = id))

    fun clear() {
        attachments.clear()
        update(ChatInput())
    }

    suspend fun prepare(api: KwanwooApi): SendChatMessageRequest {
        val photos = attachments.photos
        if (photos.isNotEmpty()) {
            val id = attachments.uploadId ?: api.uploadChatPhotos(roomId, photos.toList()).also(attachments::uploaded)
            return SendChatMessageRequest(id, "사진을 보냈습니다", "IMAGE", roomId)
        }
        val draft = value
        val prepared = api.prepareChatText(roomId, draft.text, draft.replyId, draft.pending)
        update(value.copy(pending = prepared))
        return prepared.request
    }

    fun confirm(id: String): Boolean {
        val pending = value.pending
        if (pending?.request?.id != id) {
            if (attachments.uploadId != id) return false
            attachments.clear()
            return true
        }
        val unchanged = value.text.trim() == pending.original && value.replyId == pending.request.replyToId
        update(if (unchanged) ChatInput() else value.copy(pending = null))
        return true
    }
}
