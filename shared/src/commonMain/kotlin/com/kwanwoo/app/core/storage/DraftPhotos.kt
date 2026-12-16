package com.kwanwoo.app.core.storage

import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.Serializable

@Serializable
internal data class DraftPhoto(val filename: String, val mediaType: String, val length: Long) {
    constructor(photo: PhotoAttachment) : this(photo.filename, photo.mediaType, photo.length)
}

private val photoName = Regex("photo-[0-9a-f-]{36}\\.(jpg|png|gif)")

internal fun List<DraftPhoto>.restorePhotos(folder: Path?): List<PhotoAttachment> {
    if (folder == null) return emptyList()
    return take(MAX_ATTACHMENTS).mapNotNull { photo ->
        if (!photoName.matches(photo.filename)) return@mapNotNull null
        val file = Path(folder, photo.filename)
        if (!SystemFileSystem.exists(file)) return@mapNotNull null
        PhotoAttachment(file, photo.filename, photo.mediaType, photo.length)
    }
}

internal fun EditorDraftStore.chatDirectory(memberId: Long): Path? =
    photoDirectory?.takeIf { memberId > 0 }?.let { Path(it, "chat-$memberId") }

internal fun EditorDraftStore.boardDirectory(memberId: Long): Path? =
    photoDirectory?.takeIf { memberId > 0 }?.let { Path(it, memberId.toString()) }

internal fun EditorDraftStore.clearBoardDraftFiles(memberId: Long) {
    clearDraftDirectory(boardDirectory(memberId))
}

internal fun EditorDraftStore.clearPhotoDrafts(memberId: Long) {
    clearBoardDraftFiles(memberId)
    clearDraftDirectory(chatDirectory(memberId))
}

private fun clearDraftDirectory(directory: Path?) {
    if (directory == null) return
    runCatching {
        if (SystemFileSystem.exists(directory)) {
            SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it, mustExist = false) }
            SystemFileSystem.delete(directory, mustExist = false)
        }
    }
}
