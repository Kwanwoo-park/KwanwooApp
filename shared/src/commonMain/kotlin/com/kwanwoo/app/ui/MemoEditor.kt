package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.IncomingShare
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MemoColor
import com.kwanwoo.app.data.RemoteMemo
import com.kwanwoo.app.data.groupedDigits
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class)
@Composable
internal fun MemoEditor(
    api: KwanwooApi,
    initial: RemoteMemo?,
    onUnauthorized: () -> Unit,
    share: IncomingShare? = null,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val editor = remember(api, initial?.id, share?.id) { MemoEditorState(api, initial, share, onUnauthorized) }

    fun closeEditor() {
        if (editor.writing) return
        if (editor.dirty) editor.showDialog(MemoDialog.CLOSE) else onBack()
    }

    SystemBackHandler(::closeEditor)
    LaunchedEffect(editor) {
        snapshotFlow { Triple(editor.fields.title, editor.fields.content, editor.canAutosave) }
            .debounce(1_000)
            .collect {
                if (editor.canAutosave && editor.textChanged()) editor.save(MemoWrite.DRAFT)
            }
    }
    val pending = editor.saved?.takeIf { it.pending && !editor.conflict }
    LaunchedEffect(editor, pending?.id, pending?.version) {
        if (pending != null) editor.monitor(pending)
    }

    val fields = editor.fields
    fun changeSettings(updated: MemoFields) {
        editor.fields = updated
        if (editor.saved != null) scope.launch { editor.save(MemoWrite.SETTINGS) }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        AppHeader(
            title = if (editor.saved == null) "새 메모" else "메모",
            leading = {
                IconButton(enabled = !editor.writing, onClick = ::closeEditor) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") }
            },
            trailing = {
                if (editor.saved != null) IconButton(enabled = !editor.writing && !editor.conflict, onClick = { editor.showDialog(MemoDialog.DELETE) }) {
                    Icon(Icons.Outlined.DeleteOutline, "메모 삭제")
                }
                TextButton(enabled = !editor.writing && !editor.conflict && (editor.saved != null || fields.hasText), onClick = {
                    scope.launch { editor.save(MemoWrite.SAVE) }
                }) { Text("저장") }
            },
        )
        if (editor.writing) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (editor.conflict) {
                Text(editor.error ?: "서버에서 메모가 변경되었습니다. 내용을 확인한 뒤 다시 열어 주세요.", color = MaterialTheme.colorScheme.error)
                if (editor.saved != null) TextButton(enabled = !editor.writing, onClick = { editor.showDialog(MemoDialog.RELOAD) }) { Text("서버 메모 다시 열기") }
            } else if (editor.error != null) {
                Text(editor.error.orEmpty(), color = MaterialTheme.colorScheme.error)
            } else if (editor.saved?.pending == true) {
                Text("임시 저장됨", style = MaterialTheme.typography.labelMedium)
            } else if (editor.saved != null && !editor.dirty) {
                Text("저장됨", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedTextField(fields.title, { if (it.length <= 120) editor.fields = fields.copy(title = it) }, label = { Text("제목") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                state = fields.body,
                inputTransformation = memoInput,
                label = { Text("본문") }, supportingText = { Text("${fields.content.length.toLong().groupedDigits()} / 20,000자") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 210.dp),
            )
            val canChangeSettings = !editor.writing && !editor.conflict
            PreferenceSwitch("상단 고정", fields.pinned, canChangeSettings) { pinned ->
                changeSettings(fields.copy(pinned = pinned))
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(MemoColor.entries) { option ->
                    MemoColorChip(option, fields.color == option, enabled = canChangeSettings) { changeSettings(fields.copy(color = option)) }
                }
            }
        }
    }

    editor.dialog?.let { MemoConfirmation(it, editor, onBack) }
}

@Composable
private fun MemoConfirmation(dialog: MemoDialog, editor: MemoEditorState, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val dismiss = { editor.showDialog(null) }
    val title = when (dialog) {
        MemoDialog.CLOSE -> "저장하지 않은 변경이 있습니다"
        MemoDialog.DELETE -> "메모를 삭제할까요?"
        MemoDialog.RELOAD -> "서버에 저장된 내용으로 바꿀까요?"
    }
    val confirm = when (dialog) {
        MemoDialog.CLOSE -> "나가기"
        MemoDialog.DELETE -> "삭제"
        MemoDialog.RELOAD -> "다시 열기"
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = when (dialog) {
            MemoDialog.CLOSE -> null
            MemoDialog.DELETE -> editor.error?.let { { FeatureError(it) } }
            MemoDialog.RELOAD -> ({ Text("현재 편집 중인 내용이 사라집니다.") })
        },
        dismissButton = {
            TextButton(enabled = !editor.writing, onClick = dismiss) {
                Text(if (dialog == MemoDialog.CLOSE) "계속 편집" else "취소")
            }
        },
        confirmButton = {
            TextButton(enabled = !editor.writing, onClick = {
                when (dialog) {
                    MemoDialog.CLOSE -> onBack()
                    MemoDialog.DELETE -> scope.launch { if (editor.delete()) onBack() }
                    MemoDialog.RELOAD -> scope.launch { editor.reload() }
                }
            }) { Text(confirm) }
        },
    )
}
