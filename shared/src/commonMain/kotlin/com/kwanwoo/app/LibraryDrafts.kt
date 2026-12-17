package com.kwanwoo.app

import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.draftTimestampKey
import com.kwanwoo.app.core.storage.editorDraftKey
import com.kwanwoo.app.core.storage.readDraft
import com.kwanwoo.app.feature.board.BoardDraft
import com.kwanwoo.app.feature.chat.ChatInput
import com.kwanwoo.app.feature.chat.ChatPhotoDraft
import com.kwanwoo.app.feature.memo.MemoDraft
import com.kwanwoo.app.feature.memo.label

internal enum class DraftType(val label: String) {
    BOARD("게시글"), MEMO("메모"), CHAT("채팅")
}

internal sealed class DraftRow(val type: DraftType, val title: String, val updated: Long) {
    class Board(updated: Long) : DraftRow(DraftType.BOARD, "게시글 이어 쓰기", updated)
    class Memo(val draft: MemoDraft, title: String, updated: Long) : DraftRow(DraftType.MEMO, title, updated)
    class Chat(val roomId: String, title: String, updated: Long) : DraftRow(DraftType.CHAT, title, updated)
}

internal fun draftRows(store: EditorDraftStore, owner: Long): List<DraftRow> {
    if (owner <= 0) return emptyList()
    val prefix = editorDraftKey(owner, "")
    val keys = store.keys(prefix).mapTo(mutableSetOf()) { it.removePrefix(prefix) }
    fun updated(key: String) = draftTimestampKey(prefix + key)?.let(store::read)?.toLongOrNull() ?: 0L

    val rows = mutableListOf<DraftRow>()
    if ("board" in keys || "board-photos" in keys) {
        rows += DraftRow.Board(maxOf(updated("board"), updated("board-photos")))
    }
    val rooms = mutableSetOf<String>()
    for (key in keys) {
        when {
            key.startsWith("memo:") -> {
                val draft = MemoDraft.fromKey(store, owner, prefix + key) ?: continue
                val backup = draft.read() ?: continue
                rows += DraftRow.Memo(draft, backup.label, updated(key))
            }
            key.startsWith("chat:") || key.startsWith("chat-photos:") -> rooms += key.substringAfter(':')
        }
    }
    for (room in rooms) {
        val textKey = "chat:$room"
        val photoKey = "chat-photos:$room"
        val input = store.readDraft<ChatInput>(prefix + textKey)
        val hasPhotos = photoKey in keys
        if (room.isBlank() || (input == null && !hasPhotos)) continue
        val time = maxOf(updated(textKey), updated(photoKey))
        rows += DraftRow.Chat(room, chatLabel(input, hasPhotos), time)
    }
    return rows.sortedByDescending { it.updated }
}

private fun chatLabel(input: ChatInput?, hasPhotos: Boolean): String = buildList {
    input?.text?.takeIf { it.isNotBlank() }?.let { add(it.take(90)) }
    if (hasPhotos) add("미전송 사진")
    if (input?.pending != null) add("전송 확인 필요")
}.joinToString(" · ").ifBlank { "답장 이어 쓰기" }

internal fun DraftRow.delete(store: EditorDraftStore, owner: Long) {
    when (this) {
        is DraftRow.Memo -> draft.write(null)
        is DraftRow.Board -> {
            BoardDraft(store, owner).clear()
            store.write(editorDraftKey(owner, "board"), null)
        }
        is DraftRow.Chat -> {
            ChatPhotoDraft(store, owner, roomId).clear()
            store.write(editorDraftKey(owner, "chat:$roomId"), null)
        }
    }
}
