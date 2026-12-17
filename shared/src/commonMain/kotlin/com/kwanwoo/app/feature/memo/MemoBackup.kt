package com.kwanwoo.app.feature.memo

import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.editorDraftKey
import com.kwanwoo.app.core.storage.readDraft
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class MemoBackup(
    val title: String,
    val content: String,
    val color: MemoColor,
    val pinned: Boolean,
    val version: Long?,
    val creationKey: String,
    val unconfirmed: MemoSave?,
)

internal val MemoBackup.label: String
    get() = title.ifBlank { content }.lineSequence().first().take(70).ifBlank { "제목 없는 메모" }

// Only the current member and original memo may use this retry record.
internal class MemoDraft(
    private val store: EditorDraftStore,
    private val memberId: Long,
    val id: Long?,
    shareId: String? = null,
) {
    private var key = editorDraftKey(memberId, "memo:" + (id ?: shareId?.let { "share:$it" } ?: "new"))

    companion object {
        fun fromKey(store: EditorDraftStore, owner: Long, key: String): MemoDraft? {
            val prefix = editorDraftKey(owner, "memo:")
            if (owner <= 0 || !key.startsWith(prefix)) return null
            val part = key.removePrefix(prefix)
            return when {
                part == "new" -> MemoDraft(store, owner, null)
                part.startsWith("share:") -> MemoDraft(store, owner, null, part.removePrefix("share:"))
                else -> part.toLongOrNull()?.takeIf { it > 0 && it.toString() == part }?.let { MemoDraft(store, owner, it) }
            }
        }

        fun list(store: EditorDraftStore, owner: Long): List<MemoDraft> {
            if (owner <= 0) return emptyList()
            return store.keys(editorDraftKey(owner, "memo:")).sorted()
                .mapNotNull { fromKey(store, owner, it) }
                .filter { it.read() != null }
        }
    }

    val label: String get() = read()?.label ?: "메모"

    fun read(): MemoBackup? = if (memberId > 0) store.readDraft(key) else null

    fun write(data: MemoBackup?) {
        if (memberId <= 0) return
        val encoded = data?.let { Json.encodeToString(it) }
        if (store.read(key) != encoded) store.write(key, encoded)
    }

    fun savedAs(id: Long) {
        val next = editorDraftKey(memberId, "memo:$id")
        if (key == next) return
        write(null)
        key = next
    }
}
