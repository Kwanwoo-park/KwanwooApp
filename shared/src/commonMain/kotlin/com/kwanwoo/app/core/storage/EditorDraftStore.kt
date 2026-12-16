package com.kwanwoo.app.core.storage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.BoardVisibility
import kotlinx.io.files.Path
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal interface EditorDraftStore {
    val photoDirectory: Path? get() = null
    fun keys(prefix: String): List<String>
    fun read(key: String): String?
    fun write(key: String, value: String?)
    fun clearMember(memberId: Long)
}

@Composable
internal expect fun rememberDraftStore(): EditorDraftStore

@Serializable
internal data class EditorText(val title: String = "", val content: String = "", val visibility: BoardVisibility)

internal fun editorDraftKey(memberId: Long, kind: String): String = "editor.$memberId.$kind"

internal class EditorDraft(
    private val store: EditorDraftStore,
    private val key: String?,
    private val original: EditorText,
    autoSave: Boolean,
    restoreVisibility: Boolean,
) {
    private val saved = key?.let(store::read)?.let { runCatching { Json.decodeFromString<EditorText>(it) }.getOrNull() }

    var text by mutableStateOf(saved?.let { if (restoreVisibility) it else it.copy(visibility = original.visibility) } ?: original)
        private set
    var enabled by mutableStateOf(key != null && (autoSave || saved != null))
        private set
    var hasStoredDraft by mutableStateOf(saved != null)
        private set

    fun update(value: EditorText) {
        text = value
        persist()
    }

    fun enable(value: Boolean) {
        enabled = value && key != null
        persist()
    }

    fun clear(restoreOriginal: Boolean = false) {
        key?.let { store.write(it, null) }
        hasStoredDraft = false
        if (restoreOriginal) text = original
    }

    private fun persist() {
        val storageKey = key ?: return
        val save = enabled && text != original
        store.write(storageKey, if (save) Json.encodeToString(text) else null)
        hasStoredDraft = save
    }
}

@Composable
internal fun rememberEditorDraft(
    memberId: Long, kind: String, original: EditorText, autoSave: Boolean, restoreVisibility: Boolean = true,
): EditorDraft {
    val store = rememberDraftStore()
    return remember(store, memberId, kind, original) {
        EditorDraft(store, memberId.takeIf { it > 0 }?.let { editorDraftKey(it, kind) }, original, autoSave, restoreVisibility)
    }
}
