package com.kwanwoo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.retryDelayMillis
import com.kwanwoo.app.data.IncomingShare
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MemoColor
import com.kwanwoo.app.data.MemoPage
import com.kwanwoo.app.data.MemoRequest
import com.kwanwoo.app.data.RemoteMemo
import com.kwanwoo.app.data.RemoteMemoSummary
import com.kwanwoo.app.data.createMemo
import com.kwanwoo.app.data.deleteMemo
import com.kwanwoo.app.data.groupedDigits
import com.kwanwoo.app.data.loadMemo
import com.kwanwoo.app.data.loadMemoStatus
import com.kwanwoo.app.data.loadMemos
import com.kwanwoo.app.data.reloadMemo
import com.kwanwoo.app.data.saveMemoDraft
import com.kwanwoo.app.data.saveMemoSettings
import com.kwanwoo.app.data.updateMemo
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Composable
internal fun MemoScreen(api: KwanwooApi, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var pinnedOnly by remember { mutableStateOf(false) }
    var color by remember { mutableStateOf<MemoColor?>(null) }
    var page by remember(query, pinnedOnly, color) { mutableIntStateOf(0) }
    var memoList by remember(query, pinnedOnly, color) { mutableStateOf(emptyList<RemoteMemoSummary>()) }
    var lastPage by remember(query, pinnedOnly, color) { mutableStateOf<MemoPage?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var opening by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var selectedMemo by remember { mutableStateOf<RemoteMemo?>(null) }

    if (editorOpen) {
        MemoEditor(api, selectedMemo, onUnauthorized) {
            editorOpen = false
            selectedMemo = null
            page = 0
            refresh++
        }
        return
    }
    SystemBackHandler(onBack)

    LaunchedEffect(query, pinnedOnly, color, page, refresh) {
        loading = true
        error = null
        try {
            if (page == 0 && query.isNotBlank()) delay(250)
            val result = api.loadMemos(query.trim(), pinnedOnly, color, page)
            memoList = if (page == 0) result.content else (memoList + result.content).distinctBy { it.id }
            lastPage = result
        } catch (exception: Exception) {
            error = exception.requestError("메모를 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        AppHeader(
            title = "개인 메모",
            leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            trailing = {
                IconButton(enabled = !loading && !opening, onClick = { page = 0; refresh++ }) {
                    Icon(Icons.Outlined.Refresh, "메모 목록 새로고침")
                }
                TextButton(enabled = !opening, onClick = { editorOpen = true }) { Text("새 메모") }
            },
        )
        OutlinedTextField(
            value = query, onValueChange = { if (it.length <= 200) query = it }, singleLine = true,
            label = { Text("메모 검색") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip(selected = pinnedOnly, onClick = { pinnedOnly = !pinnedOnly }, label = { Text("고정됨") }) }
            items(MemoColor.entries) { option ->
                MemoColorChip(option, color == option) { color = if (color == option) null else option }
            }
        }
        lastPage?.let { result ->
            val counts = listOfNotNull(
                result.totalCount?.let { "전체 ${it.groupedDigits()}개" },
                result.pinnedCount?.let { "고정 ${it.groupedDigits()}개" },
                result.matchedCount?.takeIf { query.isNotBlank() || pinnedOnly || color != null }?.let { "검색 결과 ${it.groupedDigits()}개" },
            )
            if (counts.isNotEmpty()) Text(counts.joinToString(" · "), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
        }
        if (loading || opening) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { refresh++ }) { Text("다시 시도") }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!loading && error == null && memoList.isEmpty()) item { Text("표시할 메모가 없습니다") }
            items(memoList, key = { it.id }) { memo ->
                Card(Modifier.fillMaxWidth().clickable(enabled = !opening) {
                    if (!opening) scope.launch {
                        opening = true
                        error = null
                        try {
                            selectedMemo = api.loadMemo(memo.id)
                            editorOpen = true
                        } catch (exception: Exception) {
                            error = exception.requestError("메모를 열지 못했습니다", onUnauthorized)
                        } finally {
                            opening = false
                        }
                    }
                }) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MemoColorDot(memo.color)
                            Text(memo.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (memo.pinned) Text("고정됨", style = MaterialTheme.typography.labelSmall)
                        }
                        if (memo.preview.isNotBlank()) Text(memo.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (lastPage?.let { it.page + 1 < it.totalPages } == true && !loading && error == null) item {
                TextButton(onClick = { page++ }, modifier = Modifier.fillMaxWidth()) { Text("더 보기") }
            }
        }
    }
}

private data class MemoFields(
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

private enum class MemoWrite { DRAFT, SAVE, SETTINGS }

private data class MemoSave(val id: Long?, val request: MemoRequest, val kind: MemoWrite)

@OptIn(ExperimentalUuidApi::class, FlowPreview::class)
@Composable
internal fun MemoEditor(api: KwanwooApi, initial: RemoteMemo?, onUnauthorized: () -> Unit, share: IncomingShare? = null, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val creationKey = remember { share?.id ?: Uuid.random().toString() }
    var saved by remember { mutableStateOf(initial) }
    var fields by remember {
        mutableStateOf(initial?.fields() ?: MemoFields(body = TextFieldState(share?.payload?.text.orEmpty())))
    }
    var writeInProgress by remember { mutableStateOf(false) }
    var unconfirmedSave by remember { mutableStateOf<MemoSave?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf(initial?.conflicted == true) }
    var confirmClose by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmReload by remember { mutableStateOf(false) }

    fun textChanged(): Boolean {
        val current = saved ?: return fields.hasText
        return current.title != fields.normalizedTitle || current.content != fields.content
    }

    fun settingsChanged(): Boolean {
        val current = saved ?: return false
        return current.color != fields.color || current.pinned != fields.pinned
    }

    fun canAutosave(): Boolean {
        val dialogOpen = confirmClose || confirmDelete || confirmReload
        return !dialogOpen && !writeInProgress && !conflict && unconfirmedSave == null
    }

    suspend fun submit(save: MemoSave) {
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
        if (writeInProgress || conflict) return
        writeInProgress = true
        error = null
        try {
            // A lost response can still mean the server saved the memo. Retry the same operation first.
            unconfirmedSave?.let { submit(it) }
            if (conflict) return
            val shouldWrite = when (kind) {
                MemoWrite.DRAFT -> textChanged()
                MemoWrite.SETTINGS -> settingsChanged()
                MemoWrite.SAVE -> true
            }
            if (!shouldWrite) return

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
        } catch (exception: Exception) {
            error = exception.requestError("메모를 저장하지 못했습니다", onUnauthorized)
            if (exception is ApiException && exception.statusCode == 409) conflict = true
        } finally {
            writeInProgress = false
        }
    }

    fun closeEditor() {
        if (writeInProgress) return
        if (textChanged() || settingsChanged() || unconfirmedSave != null) confirmClose = true else onBack()
    }

    fun changeSettings(updated: MemoFields) {
        fields = updated
        if (saved != null) scope.launch { save(MemoWrite.SETTINGS) }
    }

    SystemBackHandler(::closeEditor)

    LaunchedEffect(Unit) {
        snapshotFlow { Triple(fields.title, fields.content, canAutosave()) }
            .debounce(1_000)
            .collect {
                if (canAutosave() && textChanged()) save(MemoWrite.DRAFT)
            }
    }

    val pending = saved?.takeIf { it.pending && !conflict }
    LaunchedEffect(pending?.id, pending?.version) {
        if (pending == null) return@LaunchedEffect
        var wait = 2_500L
        repeat(20) {
            delay(wait)
            wait = 2_500L
            if (writeInProgress) return@repeat
            try {
                val status = api.loadMemoStatus(pending.id)
                if (saved?.version != pending.version || writeInProgress) return@repeat
                if (status.conflicted || status.version != pending.version) {
                    conflict = true
                    return@LaunchedEffect
                }
                if (!status.pending) {
                    saved = saved?.copy(pending = false)
                    return@LaunchedEffect
                }
            } catch (exception: Exception) {
                val message = exception.requestError("저장 상태를 확인하지 못했습니다", onUnauthorized)
                if (exception is ApiException && exception.statusCode == 404) {
                    error = message
                    conflict = true
                    return@LaunchedEffect
                }
                if (exception is ApiException && exception.statusCode == 401) return@LaunchedEffect
                wait = exception.retryDelayMillis(wait)
            }
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        AppHeader(
            title = if (saved == null) "새 메모" else "메모",
            leading = {
                IconButton(enabled = !writeInProgress, onClick = ::closeEditor) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") }
            },
            trailing = {
                if (saved != null) IconButton(enabled = !writeInProgress && !conflict, onClick = { error = null; confirmDelete = true }) {
                    Icon(Icons.Outlined.DeleteOutline, "메모 삭제")
                }
                TextButton(enabled = !writeInProgress && !conflict && (saved != null || fields.hasText), onClick = {
                    scope.launch { save(MemoWrite.SAVE) }
                }) { Text("저장") }
            },
        )
        if (writeInProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (conflict) {
                Text(error ?: "서버에서 메모가 변경되었습니다. 내용을 확인한 뒤 다시 열어 주세요.", color = MaterialTheme.colorScheme.error)
                if (saved != null) TextButton(enabled = !writeInProgress, onClick = { confirmReload = true }) { Text("서버 메모 다시 열기") }
            } else if (error != null) {
                Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
            } else if (saved?.pending == true) {
                Text("임시 저장됨", style = MaterialTheme.typography.labelMedium)
            } else if (saved != null && !textChanged() && !settingsChanged()) {
                Text("저장됨", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedTextField(fields.title, { if (it.length <= 120) fields = fields.copy(title = it) }, label = { Text("제목") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                state = fields.body,
                inputTransformation = memoInput,
                label = { Text("본문") }, supportingText = { Text("${fields.content.length.toLong().groupedDigits()} / 20,000자") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 210.dp),
            )
            val canChangeSettings = !writeInProgress && !conflict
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

    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("저장하지 않은 변경이 있습니다") },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("계속 편집") } },
        confirmButton = { TextButton(enabled = !writeInProgress, onClick = onBack) { Text("나가기") } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { if (!writeInProgress) confirmDelete = false },
        title = { Text("메모를 삭제할까요?") },
        text = error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(enabled = !writeInProgress, onClick = { confirmDelete = false }) { Text("취소") } },
        confirmButton = { TextButton(enabled = !writeInProgress, onClick = {
            val memo = saved
            if (memo != null && !writeInProgress) scope.launch {
                writeInProgress = true
                error = null
                try {
                    api.deleteMemo(memo.id, memo.version)
                    onBack()
                } catch (exception: Exception) {
                    error = exception.requestError("메모를 삭제하지 못했습니다", onUnauthorized)
                    if (exception is ApiException && exception.statusCode == 409) {
                        conflict = true
                        confirmDelete = false
                    }
                } finally {
                    writeInProgress = false
                }
            }
        }) { Text("삭제") } },
    )
    if (confirmReload) AlertDialog(
        onDismissRequest = { if (!writeInProgress) confirmReload = false },
        title = { Text("서버에 저장된 내용으로 바꿀까요?") },
        text = { Text("현재 편집 중인 내용이 사라집니다.") },
        dismissButton = { TextButton(enabled = !writeInProgress, onClick = { confirmReload = false }) { Text("취소") } },
        confirmButton = { TextButton(enabled = !writeInProgress, onClick = {
            val id = saved?.id
            if (id != null && !writeInProgress) scope.launch {
                writeInProgress = true
                error = null
                try {
                    val latest = api.loadMemo(id)
                    val refreshed = if (latest.conflicted) api.reloadMemo(id, latest.version) else latest
                    saved = refreshed
                    fields = refreshed.fields()
                    unconfirmedSave = null
                    conflict = refreshed.conflicted
                } catch (exception: Exception) {
                    error = exception.requestError("서버 메모를 불러오지 못했습니다", onUnauthorized)
                } finally {
                    writeInProgress = false
                    confirmReload = false
                }
            }
        }) { Text("다시 열기") } },
    )
}

@Composable
private fun MemoColorChip(color: MemoColor, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val label = when (color) {
        MemoColor.LAVENDER -> "라벤더"
        MemoColor.MINT -> "민트"
        MemoColor.AMBER -> "노랑"
        MemoColor.ROSE -> "분홍"
    }
    FilterChip(selected, onClick, label = { Text(label) }, enabled = enabled, leadingIcon = { MemoColorDot(color) })
}

@Composable
private fun MemoColorDot(color: MemoColor) {
    Box(Modifier.size(10.dp).background(when (color) {
        MemoColor.LAVENDER -> Color(0xFF967BD3)
        MemoColor.MINT -> Color(0xFF329D82)
        MemoColor.AMBER -> Color(0xFFB57C10)
        MemoColor.ROSE -> Color(0xFFD06E94)
    }, CircleShape))
}
