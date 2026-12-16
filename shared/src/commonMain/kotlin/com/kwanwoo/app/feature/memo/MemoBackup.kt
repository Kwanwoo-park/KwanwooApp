package com.kwanwoo.app.feature.memo

import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.editorDraftKey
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

// Only the current member and original memo may use this retry record.
internal class MemoDraft(
    private val store: EditorDraftStore,
    private val memberId: Long,
    val id: Long?,
    shareId: String? = null,
) {
    private var key = editorDraftKey(memberId, "memo:" + (id ?: shareId?.let { "share:$it" } ?: "new"))

    companion object {
        fun list(store: EditorDraftStore, owner: Long): List<MemoDraft> {
            if (owner <= 0) return emptyList()
            val prefix = editorDraftKey(owner, "memo:")
            return store.keys(prefix).sorted().mapNotNull { key ->
                val part = key.removePrefix(prefix)
                when {
                    part == "new" -> MemoDraft(store, owner, null)
                    part.startsWith("share:") -> MemoDraft(store, owner, null, part.removePrefix("share:"))
                    else -> part.toLongOrNull()?.let { MemoDraft(store, owner, it) }
                }
            }.filter { it.read() != null }
        }
    }

    val label: String get() {
        val data = read() ?: return "메모"
        return data.title.ifBlank { data.content }.lineSequence().first().take(70).ifBlank { "제목 없는 메모" }
    }

    fun read(): MemoBackup? {
        if (memberId <= 0) return null
        val raw = store.read(key) ?: return null
        return runCatching { Json.decodeFromString<MemoBackup>(raw) }.getOrNull()
    }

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
