package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

@Serializable
private data class DraftPhoto(val filename: String, val mediaType: String, val length: Long)

@Serializable
private data class BoardSubmission(val id: String, val text: EditorText, val files: List<String>)

@Serializable
private data class SavedBoardDraft(val photos: List<DraftPhoto>, val submission: BoardSubmission? = null, val lastShare: String? = null)

private val photoName = Regex("photo-[0-9a-f-]{36}\\.(jpg|png|gif)")

private fun EditorDraftStore.boardDirectory(memberId: Long): Path? =
    photoDirectory?.takeIf { memberId > 0 }?.let { Path(it, memberId.toString()) }

internal fun EditorDraftStore.clearBoardDraftFiles(memberId: Long) {
    val directory = boardDirectory(memberId) ?: return
    runCatching {
        if (SystemFileSystem.exists(directory)) {
            SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it, mustExist = false) }
            SystemFileSystem.delete(directory, mustExist = false)
        }
    }
}

internal class BoardDraft(private val store: EditorDraftStore, private val memberId: Long) {
    val directory = store.boardDirectory(memberId)
    private val key = editorDraftKey(memberId, "board-photos")
    private val saved = store.read(key)?.let { runCatching { Json.decodeFromString<SavedBoardDraft>(it) }.getOrNull() }
    private var lastShare = saved?.lastShare
    private var pending = saved?.submission
    private val attachments = mutableStateListOf<PhotoAttachment>().apply {
        val folder = directory
        if (folder != null) {
            saved?.photos.orEmpty().take(MAX_ATTACHMENTS).forEach { photo ->
                if (photoName.matches(photo.filename)) {
                    val path = Path(folder, photo.filename)
                    if (SystemFileSystem.exists(path)) add(PhotoAttachment(path, photo.filename, photo.mediaType, photo.length))
                }
            }
        }
    }
    val photos: List<PhotoAttachment> get() = attachments

    fun add(incoming: List<PhotoAttachment>) {
        val available = MAX_ATTACHMENTS - attachments.size
        attachments.addAll(incoming.take(available))
        incoming.drop(available).forEach(PhotoAttachment::discard)
        persist()
    }

    suspend fun importShare(share: IncomingShare): String? {
        if (lastShare == share.id) return null
        val target = directory ?: return "사진을 보관할 수 없습니다."
        val selection = collectPhotos(share.payload.files, MAX_ATTACHMENTS - photos.size) { file ->
            SystemFileSystem.source(Path(share.folder, file)).buffered().use { cachePhoto(it, target) }
        }
        lastShare = share.id
        add(selection.photos)
        return selection.error ?: share.payload.error
    }

    fun remove(photo: PhotoAttachment) {
        if (attachments.remove(photo)) {
            persist()
            photo.discard()
        }
    }

    fun submissionId(text: EditorText): String {
        val filenames = photos.map(PhotoAttachment::filename)
        val request = pending?.takeIf { it.text == text && it.files == filenames }
            ?: BoardSubmission(Uuid.random().toString(), text, filenames)
        pending = request
        persist()
        return request.id
    }

    fun clear() {
        store.write(key, null)
        pending = null
        attachments.forEach(PhotoAttachment::discard)
        attachments.clear()
        store.clearBoardDraftFiles(memberId)
    }

    private fun persist() {
        if (directory == null) return
        val savedPhotos = photos.map { DraftPhoto(it.filename, it.mediaType, it.length) }
        val record = SavedBoardDraft(savedPhotos, pending, lastShare)
        store.write(key, if (savedPhotos.isEmpty()) null else Json.encodeToString(record))
    }
}

@Composable
internal fun rememberBoardDraft(memberId: Long): BoardDraft {
    val store = rememberDraftStore()
    return remember(store, memberId) { BoardDraft(store, memberId) }
}
