package com.kwanwoo.app.feature.memo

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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.storage.IncomingShare
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.PreferenceSwitch
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.requestError
import kotlin.time.TimeSource
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class)
@Composable
internal fun MemoEditor(
    api: KwanwooApi,
    initial: RemoteMemo?,
    memberId: Long,
    onUnauthorized: () -> Unit,
    share: IncomingShare? = null,
    local: MemoDraft? = null,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = rememberDraftStore()
    val editor = remember(api, memberId, initial?.id, share?.id, store, local) {
        MemoEditorState(api, initial, share, local ?: MemoDraft(store, memberId, initial?.id, share?.id), onUnauthorized)
    }
    if (editor.hasRecovery) {
        RecoveryDialog(editor, onBack)
        return
    }
    DisposableEffect(editor) {
        onDispose { editor.keepDraft() }
    }

    var versions by remember { mutableStateOf(false) }
    if (versions && editor.saved != null) {
        MemoVersions(api, editor.saved!!.id, editor.fields, onUnauthorized) { versions = false }
    }

    fun closeEditor() {
        if (editor.writing) return
        if (editor.dirty) editor.showDialog(MemoDialog.CLOSE) else onBack()
    }

    SystemBackHandler(::closeEditor)
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var title by remember(editor, editor.fields.body) { mutableStateOf(TextFieldValue(editor.fields.title)) }
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(editor) {
        snapshotFlow { editor.fields to editor.fields.content }
            .debounce(300L)
            .collect { editor.keepDraft() }
    }
    LaunchedEffect(editor, foreground) {
        if (!foreground) editor.keepDraft()
    }
    LaunchedEffect(editor, editor.fields.body) {
        val clock = TimeSource.Monotonic.markNow()
        val timer = MemoAutosave()
        fun composing() = title.composition != null || editor.fields.body.composition != null
        snapshotFlow {
            val fields = editor.fields
            MemoInputState(fields.title, fields.content, editor.canAutosave && editor.textChanged(),
                composing(), lifecycle.isAtLeast(Lifecycle.State.STARTED))
        }.debounce { input -> timer.delayMillis(input, clock.elapsedNow().inWholeMilliseconds) }
            .collect {
                if (editor.canAutosave && !composing() && editor.textChanged()) {
                    timer.reset()
                    editor.save(MemoWrite.DRAFT)
                }
            }
    }
    val pending = editor.saved?.takeIf { it.pending && !editor.conflict }
    var checkAttempt by remember(editor) { mutableIntStateOf(0) }
    LaunchedEffect(editor, pending?.id, pending?.version, foreground, checkAttempt) {
        if (pending != null && foreground) editor.monitor(pending)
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
            if (editor.saved != null && MobileFeature.MEMO_HISTORY.key in api.serverFeatures.collectAsState().value) {
                TextButton(onClick = { versions = true }, enabled = !editor.writing) { Text("변경 기록 비교 · 복구") }
            }
            if (editor.conflict) {
                Text(editor.error ?: "서버에서 메모가 변경되었습니다. 내용을 확인한 뒤 다시 열어 주세요.", color = MaterialTheme.colorScheme.error)
                if (editor.saved != null) TextButton(enabled = !editor.writing, onClick = { editor.showDialog(MemoDialog.RELOAD) }) { Text("서버 메모 다시 열기") }
            } else if (editor.error != null) {
                Text(editor.error.orEmpty(), color = MaterialTheme.colorScheme.error)
            } else if (pending != null && editor.checkDelayed) {
                Text("서버의 저장 확인이 지연되고 있습니다.")
                TextButton(onClick = { checkAttempt++ }) { Text("저장 상태 다시 확인") }
            } else if (pending != null) {
                Text("임시 저장됨", style = MaterialTheme.typography.labelMedium)
            } else if (editor.saved != null && !editor.dirty) {
                Text("저장됨", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedTextField(
                title, { value ->
                    if (value.text.length <= 120) {
                        title = value
                        editor.fields = editor.fields.copy(title = value.text)
                    }
                },
                label = { Text("제목") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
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
private fun RecoveryDialog(editor: MemoEditorState, onBack: () -> Unit) {
    val copy = editor.recoverAsCopy
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text("이 기기에 저장된 초안이 있습니다") },
        text = {
            Text(if (copy) "서버 원본이 변경됐거나 원본을 확인할 수 없습니다. 초안은 별도 메모로 복구하며 기존 메모는 유지합니다."
                else "마지막으로 작성하던 내용으로 이어서 편집할 수 있습니다.")
        },
        confirmButton = {
            TextButton(onClick = editor::recover) { Text(if (copy) "새 메모로 복구" else "이어 쓰기") }
        },
        dismissButton = {
            TextButton(onClick = editor::discardRecovery) { Text("기기 초안 삭제") }
        },
    )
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
        MemoDialog.CLOSE -> "변경 버리고 나가기"
        MemoDialog.DELETE -> "삭제"
        MemoDialog.RELOAD -> "다시 열기"
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = when (dialog) {
            MemoDialog.CLOSE -> ({
                Text("저장되지 않은 변경을 이 기기에 남겼다가 다시 열 수 있습니다.")
                TextButton(onClick = { editor.keepDraft(); onBack() }) { Text("초안 남기고 나가기") }
            })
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
                    MemoDialog.CLOSE -> {
                        editor.discardAndClose()
                        onBack()
                    }
                    MemoDialog.DELETE -> scope.launch { if (editor.delete()) onBack() }
                    MemoDialog.RELOAD -> scope.launch { editor.reload() }
                }
            }) { Text(confirm) }
        },
    )
}

@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
@Composable
private fun MemoVersions(api: KwanwooApi, id: Long, fields: MemoFields, expired: () -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<MemoSnapshot>>(emptyList()) }
    var selected by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("기록을 불러오는 중…") }
    val keys = remember { mutableMapOf<Int, String>() }
    LaunchedEffect(id) {
        try {
            val data = api.memoHistory(id)
            entries = listOf(MemoSnapshot(data.current.title, data.current.content)) + data.history
            status = ""
        } catch (e: Exception) { status = e.requestError("기록 조회 실패", expired) }
    }
    fun copy(index: Int, title: String, body: String) {
        busy = true
        val key = keys.getOrPut(index) { kotlin.uuid.Uuid.random().toString() }
        scope.launch {
            try {
                api.createMemo(MemoRequest(title, body, fields.color, false, null, key, key), false)
                status = "새 메모에 복원했어요. 기존 글은 유지됩니다."
            } catch (e: Exception) { status = e.requestError("복구 실패", expired) }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("변경 기록") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (status.isNotEmpty()) Text(status)
            entries.forEachIndexed { index, item ->
                TextButton(onClick = { selected = index }) {
                    Text(if (index == 0) "현재 저장본" else item.savedAt.orEmpty().take(16).replace('T', ' ') + " · " + item.title)
                }
            }
            entries.getOrNull(selected)?.let { item ->
                Text("선택한 기록 · " + item.title, style = MaterialTheme.typography.titleMedium)
                Text(item.content)
                TextButton(onClick = { copy(selected, item.title, item.content) }, enabled = !busy) { Text("이 기록으로 새 메모 만들기") }
            }
            Text("내 입력 · " + fields.title, style = MaterialTheme.typography.titleMedium)
            Text(fields.content)
            TextButton(onClick = { copy(-1, fields.normalizedTitle, fields.content) }, enabled = !busy) { Text("내 내용으로 새 메모 만들기") }
        }
    }, confirmButton = { TextButton(onClick = close, enabled = !busy) { Text("닫기") } })
}
