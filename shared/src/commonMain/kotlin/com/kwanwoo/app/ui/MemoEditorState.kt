package com.kwanwoo.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.IncomingShare
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MemoColor
import com.kwanwoo.app.data.MemoRequest
import com.kwanwoo.app.data.RemoteMemo
import com.kwanwoo.app.data.createMemo
import com.kwanwoo.app.data.deleteMemo
import com.kwanwoo.app.data.loadMemo
import com.kwanwoo.app.data.loadMemoStatus
import com.kwanwoo.app.data.reloadMemo
import com.kwanwoo.app.data.retryDelayMillis
import com.kwanwoo.app.data.saveMemoDraft
import com.kwanwoo.app.data.saveMemoSettings
import com.kwanwoo.app.data.updateMemo
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay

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

private data class MemoSave(val id: Long?, val request: MemoRequest, val kind: MemoWrite)

internal enum class MemoDialog { CLOSE, DELETE, RELOAD }

@OptIn(ExperimentalUuidApi::class)
internal class MemoEditorState(
    private val api: KwanwooApi,
    initial: RemoteMemo?,
    private val share: IncomingShare?,
    private val onUnauthorized: () -> Unit,
) {
    private val creationKey = share?.id ?: Uuid.random().toString()
    private var unconfirmedSave by mutableStateOf<MemoSave?>(null)
    var saved by mutableStateOf(initial)
        private set
    var fields by mutableStateOf(initial?.fields() ?: MemoFields(body = TextFieldState(share?.payload?.text.orEmpty())))
    var writing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var conflict by mutableStateOf(initial?.conflicted == true)
        private set
    var dialog by mutableStateOf<MemoDialog?>(null)
        private set

    val dirty get() = textChanged() || settingsChanged() || unconfirmedSave != null
    val canAutosave get() = dialog == null && !writing && !conflict && unconfirmedSave == null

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
        share?.finish()
        unconfirmedSave = null
        conflict = saved?.conflicted == true
    }

    suspend fun save(kind: MemoWrite) {
        if (conflict) return
        write("메모를 저장하지 못했습니다") {
            // An earlier response may have been lost. Reuse its keys and version before writing newer edits.
            unconfirmedSave?.let { submit(it) }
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
            submit(operation)
        }
    }

    suspend fun delete(): Boolean {
        val memo = saved ?: return false
        return write("메모를 삭제하지 못했습니다") {
            api.deleteMemo(memo.id, memo.version)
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
        var wait = 2_500L
        repeat(20) {
            delay(wait)
            wait = 2_500L
            if (writing) return@repeat
            try {
                val status = api.loadMemoStatus(pending.id)
                if (saved?.version != pending.version || writing) return@repeat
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
    }
}
