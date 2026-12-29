package com.kwanwoo.app.feature.memo

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.core.storage.IncomingShare
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.requestError
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

internal data class MemoFields(
    val title: String = "",
    val body: TextFieldState,
    val color: MemoColor = MemoColor.LAVENDER,
    val pinned: Boolean = false,
) {
    val content: String get() = body.text.toString()
    val normalizedTitle: String get() = title.trim().ifEmpty { "제목 없는 메모" }
    val hasText: Boolean get() = title.isNotBlank() || content.isNotBlank()
}

private fun RemoteMemo.fields() = MemoFields(title, TextFieldState(content), color, pinned)

internal enum class MemoWrite { DRAFT, SAVE, SETTINGS }

@Serializable
internal data class MemoSave(val id: Long?, val request: MemoRequest, val kind: MemoWrite)

internal enum class MemoDialog { CLOSE, DELETE, RELOAD }

@OptIn(ExperimentalUuidApi::class)
internal class MemoEditorState(
    private val api: KwanwooApi,
    initial: RemoteMemo?,
    private val share: IncomingShare?,
    private val draft: MemoDraft? = null,
    initialColor: MemoColor = MemoColor.LAVENDER,
    private val onUnauthorized: () -> Unit,
) {
    private var creationKey = share?.id ?: Uuid.random().toString()
    private var closed = false
    private var recovery by mutableStateOf(draft?.read())
    val hasRecovery get() = recovery != null
    val recoverAsCopy get() = hasRecovery && (conflict || recovery?.version != saved?.version)
    var checkDelayed by mutableStateOf(false)
        private set
    private var unconfirmedSave by mutableStateOf<MemoSave?>(null)
    var saved by mutableStateOf(initial)
        private set
    var fields by mutableStateOf(initial?.fields() ?: MemoFields(body = TextFieldState(share?.payload?.text.orEmpty()), color = initialColor))
    var writing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var conflict by mutableStateOf(initial?.conflicted == true)
        private set
    var dialog by mutableStateOf<MemoDialog?>(null)
        private set

    val dirty get() = textChanged() || settingsChanged() || unconfirmedSave != null
    val canAutosave get() = !closed && !hasRecovery && dialog == null && !writing && !conflict && unconfirmedSave == null

    fun keepDraft() {
        if (draft == null || closed || hasRecovery) return
        val value = if (dirty) MemoBackup(
            fields.title, fields.content, fields.color, fields.pinned, saved?.version, creationKey, unconfirmedSave,
        ) else null
        draft.write(value)
    }

    fun recover() {
        val backup = recovery ?: return
        if (recoverAsCopy) {
            // An edit made on another device must never be replaced by a stale local draft.
            saved = null
            conflict = false
            // A previous copy may itself have lost its create response.
            creationKey = if (backup.version == null) backup.creationKey else Uuid.random().toString()
            unconfirmedSave = backup.unconfirmed?.takeIf { it.id == null && backup.version == null }
        } else {
            creationKey = backup.creationKey
            unconfirmedSave = backup.unconfirmed?.takeIf { it.id == saved?.id }
        }
        fields = MemoFields(backup.title, TextFieldState(backup.content), backup.color, backup.pinned)
        recovery = null
        keepDraft()
    }

    fun discardRecovery() {
        recovery = null
        draft?.write(null)
    }

    fun discardAndClose() {
        closed = true
        discardRecovery()
    }

    fun showDialog(next: MemoDialog?) {
        if (writing) return
        if (next == MemoDialog.DELETE) error = null
        dialog = next
    }

    fun textChanged(): Boolean {
        val current = saved ?: return fields.hasText
        return current.title != fields.normalizedTitle || current.content != fields.content
    }

    fun settingsChanged(): Boolean {
        val current = saved ?: return false
        return current.color != fields.color || current.pinned != fields.pinned
    }

    private suspend fun submit(save: MemoSave) {
        val id = save.id
        val request = save.request
        saved = if (id == null) {
            api.createMemo(request, draft = save.kind == MemoWrite.DRAFT)
        } else when (save.kind) {
            MemoWrite.SAVE -> api.updateMemo(id, request)
            MemoWrite.SETTINGS -> api.saveMemoSettings(id, request)
            MemoWrite.DRAFT -> {
                val status = api.saveMemoDraft(id, request)
                checkNotNull(saved).copy(
                    title = request.title,
                    content = request.content,
                    version = status.version,
                    pending = status.pending,
                    conflicted = status.conflicted,
                )
            }
        }
        saved?.let { draft?.savedAs(it.id) }
        share?.finish()
        unconfirmedSave = null
        conflict = saved?.conflicted == true
        keepDraft()
    }

    suspend fun save(kind: MemoWrite) {
        if (closed || conflict || hasRecovery) return
        write("메모를 저장하지 못했습니다") {
            // An earlier response may have been lost. Reuse its keys and version before writing newer edits.
            unconfirmedSave?.let {
                submit(it)
                if (kind == it.kind && !dirty) return@write
            }
            if (conflict) return@write
            if (kind == MemoWrite.DRAFT && !textChanged()) return@write
            if (kind == MemoWrite.SETTINGS && !settingsChanged()) return@write

            val current = saved
            val request = MemoRequest(
                title = fields.normalizedTitle,
                content = fields.content,
                color = fields.color,
                pinned = fields.pinned,
                version = current?.version,
                creationKey = creationKey.takeIf { current == null },
                operationKey = Uuid.random().toString(),
            )
            val operation = MemoSave(current?.id, request, kind)
            unconfirmedSave = operation
            keepDraft()
            submit(operation)
        }
    }

    suspend fun delete(): Boolean {
        val memo = saved ?: return false
        return write("메모를 삭제하지 못했습니다") {
            api.deleteMemo(memo.id, memo.version)
            discardAndClose()
        }
    }

    suspend fun reload() {
        val id = saved?.id ?: return
        write("서버 메모를 불러오지 못했습니다") {
            val latest = api.loadMemo(id)
            val refreshed = if (latest.conflicted) api.reloadMemo(id, latest.version) else latest
            saved = refreshed
            fields = refreshed.fields()
            unconfirmedSave = null
            conflict = refreshed.conflicted
            discardRecovery()
        }
        dialog = null
    }

    private suspend fun write(fallback: String, action: suspend () -> Unit): Boolean {
        if (writing) return false
        writing = true
        error = null
        return try {
            action()
            true
        } catch (exception: Exception) {
            error = exception.requestError(fallback, onUnauthorized)
            if (exception is ApiException && exception.statusCode == 409) {
                conflict = true
                dialog = null
            }
            false
        } finally {
            writing = false
        }
    }

    suspend fun monitor(pending: RemoteMemo) {
        checkDelayed = false
        var wait = 2_500L
        repeat(30) {
            delay(wait)
            wait = 2_500L
            if (writing) return@repeat
            try {
                val status = api.loadMemoStatus(pending.id)
                if (saved?.version != pending.version) return
                if (writing) return@repeat
                if (status.conflicted || status.version != pending.version) {
                    conflict = true
                    return
                }
                if (!status.pending) {
                    saved = saved?.copy(pending = false)
                    return
                }
            } catch (exception: Exception) {
                val message = exception.requestError("저장 상태를 확인하지 못했습니다", onUnauthorized)
                if (exception is ApiException && exception.statusCode == 404) {
                    error = message
                    conflict = true
                    return
                }
                if (exception is ApiException && exception.statusCode == 401) return
                wait = exception.retryDelayMillis(wait)
            }
        }
        checkDelayed = saved?.version == pending.version && saved?.pending == true && !conflict
    }
}
