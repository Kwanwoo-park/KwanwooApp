package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.storage.DraftPhoto
import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.MAX_ATTACHMENTS
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.chatDirectory
import com.kwanwoo.app.core.storage.editorDraftKey
import com.kwanwoo.app.core.storage.restorePhotos
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class SavedPhotos(val files: List<DraftPhoto>, val uploadId: String? = null)

internal class ChatPhotoDraft(
    private val store: EditorDraftStore,
    memberId: Long,
    roomId: String,
) {
    val directory = store.chatDirectory(memberId)
    private val key = editorDraftKey(memberId, "chat-photos:$roomId")
    private val items = mutableStateListOf<PhotoAttachment>()
    val photos: List<PhotoAttachment> get() = items
    var uploadId by mutableStateOf<String?>(null)
        private set

    init {
        val saved = store.read(key)?.let { runCatching { Json.decodeFromString<SavedPhotos>(it) }.getOrNull() }
        if (saved != null) {
            items.addAll(saved.files.restorePhotos(directory))
            if (items.size == saved.files.size) uploadId = saved.uploadId
            else persist()
        }
    }

    fun attach(selection: List<PhotoAttachment>) {
        val available = if (uploadId != null) 0 else MAX_ATTACHMENTS - items.size
        items.addAll(selection.take(available))
        selection.drop(available).forEach(PhotoAttachment::discard)
        persist()
    }

    fun uploaded(id: String) {
        uploadId = id
        persist()
    }

    fun remove(photo: PhotoAttachment) {
        if (uploadId != null || !items.remove(photo)) return
        persist()
        photo.discard()
    }

    fun clear() {
        store.write(key, null)
        uploadId = null
        items.forEach(PhotoAttachment::discard)
        items.clear()
    }

    private fun persist() {
        if (directory == null) return
        val record = SavedPhotos(items.map(::DraftPhoto), uploadId)
        store.write(key, if (items.isEmpty()) null else Json.encodeToString(record))
    }
}
