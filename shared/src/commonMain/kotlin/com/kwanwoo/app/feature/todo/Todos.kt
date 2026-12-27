package com.kwanwoo.app.feature.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.feature.studio.focusPath
import com.kwanwoo.app.feature.studio.studio
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.requestError
import kotlin.time.Instant
import kotlinx.coroutines.launch

private enum class TodoFilter(val label: String, val completed: Boolean? = null, val due: TodoDueFilter? = null) {
    ALL("전체"), OPEN("미완료", false), DONE("완료", true), OVERDUE("기한 지남", false, TodoDueFilter.OVERDUE),
    TODAY("오늘 할 일", false, TodoDueFilter.TODAY), UPCOMING("예정", false, TodoDueFilter.UPCOMING),
}

private data class TodoEditor(val todo: RemoteTodo? = null, val date: String? = null)

@Composable
internal fun TodoScreen(
    api: KwanwooApi,
    onBack: () -> Unit,
    onWeekReview: () -> Unit,
    onUnauthorized: () -> Unit,
    onOpenSource: (String) -> Unit,
    initialDue: TodoDueFilter? = null,
    selectedId: Long? = null,
    showList: () -> Unit = {},
    startAdding: Boolean = false,
    initialDate: String? = null,
    onFocus: (() -> Unit)? = null,
    workspaceTabs: (@Composable (Boolean) -> Unit)? = null,
) {
    val supported by api.serverFeatures.collectAsState()
    val scope = rememberCoroutineScope()
    var filter by remember(initialDue) { mutableStateOf(TodoFilter.entries.firstOrNull { initialDue != null && it.due == initialDue } ?: TodoFilter.ALL) }
    var page by remember(filter) { mutableIntStateOf(0) }
    var refresh by remember(filter) { mutableIntStateOf(0) }
    var todos by remember(filter, selectedId) { mutableStateOf(emptyList<RemoteTodo>()) }
    var hasNext by remember(filter, selectedId) { mutableStateOf(false) }
    var loading by remember(filter, selectedId) { mutableStateOf(true) }
    var listError by remember(filter, selectedId) { mutableStateOf<String?>(null) }
    var changing by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<TodoEditor?>(if (startAdding) TodoEditor(date = initialDate) else null) }
    var changeDate by remember { mutableStateOf<RemoteTodo?>(null) }
    var stopSeries by remember { mutableStateOf<RemoteTodo?>(null) }
    var deleteItem by remember { mutableStateOf<RemoteTodo?>(null) }

    SystemBackHandler(onBack)
    LaunchedEffect(filter, page, refresh, selectedId) {
        loading = true
        listError = null
        try {
            val response = selectedId?.let { TodoPage(listOf(api.loadSelectedTodo(it)), false) }
                ?: api.loadTodos(filter.completed, filter.due, page)
            todos = if (page == 0) response.list else (todos + response.list).distinctBy { it.id }
            hasNext = response.hasNext
            if (selectedId == null) api.offline?.let { cache ->
                cache.owner?.let { owner ->
                    val lines = todos.take(100).joinToString("\n") { todo ->
                        (if (todo.completed) "✓ " else "○ ") + todo.content + (todo.dateLabel?.let { " · $it" } ?: "")
                    }
                    cache.put(owner, "todos:" + filter.name, "할 일 · " + filter.label, lines.ifBlank { "할 일이 없습니다." })
                }
            }
        } catch (exception: Exception) {
            listError = exception.requestError("할 일을 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }

    fun change(action: suspend () -> Unit, onSuccess: () -> Unit = {}) {
        if (changing) return
        changing = true
        actionError = null
        scope.launch {
            try {
                action()
                onSuccess()
                if (selectedId != null) showList()
                page = 0
                refresh++
            } catch (exception: Exception) {
                actionError = exception.requestError("할 일을 변경하지 못했습니다", onUnauthorized)
            } finally {
                changing = false
            }
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        AppHeader(
            title = if (selectedId == null) "할 일" else "선택한 할 일",
            leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            trailing = {
                if (selectedId != null) {
                    TextButton(enabled = !changing, onClick = { actionError = null; showList() }) { Text("목록으로") }
                } else Row {
                    TextButton(enabled = !changing, onClick = onWeekReview) { Text("주간 회고") }
                    TextButton(enabled = !changing, onClick = { actionError = null; editor = TodoEditor() }) { Text("추가") }
                }
            },
        )
        if (selectedId == null) {
            workspaceTabs?.invoke(!changing)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TodoFilter.entries) { option ->
                    FilterChip(selected = filter == option, enabled = !changing, onClick = { filter = option }, label = { Text(option.label) })
                }
            }
        }
        if (loading || changing) LinearProgressIndicator(Modifier.fillMaxWidth())
        val error = listError ?: actionError?.takeIf { editor == null && deleteItem == null && changeDate == null && stopSeries == null }
        error?.let {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                if (listError != null) TextButton(onClick = { refresh++ }) { Text("다시 시도") }
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            if (!loading && error == null && todos.isEmpty()) item { Text("표시할 할 일이 없습니다", Modifier.padding(12.dp)) }
            items(todos, key = { it.id }) { todo ->
                TodoRow(
                    todo = todo,
                    enabled = !changing,
                    onComplete = { completed -> change({ api.setTodoDone(todo.id, completed) }) },
                    onEdit = { actionError = null; editor = TodoEditor(todo) },
                    onDate = { actionError = null; changeDate = todo },
                    onDelete = { actionError = null; deleteItem = todo },
                    onStop = { actionError = null; stopSeries = todo },
                    onOpenSource = onOpenSource,
                    onFocus = if (!todo.completed && onFocus != null && MobileFeature.STUDIO.key in supported) ({
                        change({ api.studio(focusPath(25, "TODO", todo.id), "POST") }, onFocus)
                    }) else null,
                )
            }
            if (hasNext && !loading && !changing && listError == null) item {
                TextButton(onClick = { page++ }, modifier = Modifier.fillMaxWidth()) { Text("더 보기") }
            }
        }
    }

    editor?.let { item ->
        TodoEditorDialog(api, item.todo, changing, actionError, onUnauthorized, initialDate = item.date, onDismiss = { if (!changing) editor = null }) { text, dates, frequency ->
            change({
                val todo = item.todo
                if (todo == null) api.createTodo(text, dates.due, frequency = frequency, startDate = dates.start)
                else api.updateTodo(todo.id, text)
            }, { editor = null })
        }
    }
    changeDate?.let { todo ->
        var dates by remember(todo) { mutableStateOf(TodoDates(todo.dueDate, todo.startDate)) }
        val dismiss = { if (!changing) changeDate = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("날짜 · 기간 변경") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TodoDateFields(dates, changing, allowPeriod = todo.seriesId == null && todo.frequency == null) { dates = it }
                    actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !changing, onClick = dismiss) { Text("취소") } },
            confirmButton = {
                TextButton(enabled = !changing && dates.valid, onClick = {
                    change({ api.updateTodoDueDate(todo.id, dates.due, dates.start) }, { changeDate = null })
                }) { Text("저장") }
            },
        )
    }
    stopSeries?.let { todo ->
        AlertDialog(
            onDismissRequest = { if (!changing) stopSeries = null },
            title = { Text("반복을 중단할까요?") },
            text = { Text(actionError ?: "이미 생성된 회차는 보관합니다.") },
            dismissButton = { TextButton(enabled = !changing, onClick = { stopSeries = null }) { Text("취소") } },
            confirmButton = { TextButton(enabled = !changing, onClick = {
                todo.seriesId?.let { id -> change({ api.stopTodoSeries(id) }, { stopSeries = null }) }
            }) { Text("반복 중단") } },
        )
    }
    deleteItem?.let { todo ->
        AlertDialog(
            onDismissRequest = { if (!changing) deleteItem = null },
            title = { Text(if (todo.frequency == null) "할 일을 삭제할까요?" else "이 회차를 삭제할까요?") },
            text = { Text(actionError ?: if (todo.repeatActive) "다음 회차는 예정대로 생성됩니다." else todo.content) },
            dismissButton = { TextButton(enabled = !changing, onClick = { deleteItem = null }) { Text("취소") } },
            confirmButton = {
                TextButton(enabled = !changing, onClick = { change({ api.deleteTodo(todo.id) }, { deleteItem = null }) }) { Text("삭제") }
            },
        )
    }
}

@Composable
private fun TodoRow(
    todo: RemoteTodo,
    enabled: Boolean,
    onComplete: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDate: () -> Unit,
    onDelete: () -> Unit,
    onStop: () -> Unit,
    onFocus: (() -> Unit)?,
    onOpenSource: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = todo.completed, onCheckedChange = onComplete, enabled = enabled)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(todo.content, textDecoration = if (todo.completed) TextDecoration.LineThrough else null)
            val dates = listOfNotNull(
                todo.frequency?.let { if (todo.repeatActive) "${it.label} 반복" else "${it.label} 반복 · 중단됨" },
                todo.dateLabel,
                todo.completedAt?.let { "완료 ${it.take(10)}" },
            )
            if (dates.isNotEmpty()) Text(dates.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            todo.sourceUrl?.let { url -> TextButton(onClick = { onOpenSource(url) }) { Text("원문 보기") } }
        }
        Column {
            IconButton(enabled = enabled, onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "할 일 메뉴") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (onFocus != null) DropdownMenuItem(text = { Text("25분 집중") }, onClick = { menu = false; onFocus() })
                DropdownMenuItem(text = { Text("내용 수정") }, onClick = { menu = false; onEdit() })
                DropdownMenuItem(text = { Text("날짜 · 기간 변경") }, onClick = { menu = false; onDate() })
                if (todo.repeatActive) DropdownMenuItem(text = { Text("반복 중단") }, onClick = { menu = false; onStop() })
                DropdownMenuItem(text = { Text(if (todo.frequency == null) "삭제" else "회차 삭제") }, onClick = { menu = false; onDelete() })
            }
        }
    }
    HorizontalDivider()
}

@Composable
internal fun TodoEditorDialog(
    api: KwanwooApi,
    todo: RemoteTodo?,
    busy: Boolean,
    error: String?,
    onUnauthorized: () -> Unit,
    onDismiss: () -> Unit,
    initialDate: String? = null,
    title: String = if (todo == null) "할 일 추가" else "할 일 수정",
    onSave: (String, TodoDates, TodoFrequency?) -> Unit,
) {
    var content by remember(todo) { mutableStateOf(todo?.content.orEmpty()) }
    var dates by remember(todo, initialDate) { mutableStateOf(TodoDates(todo?.dueDate ?: initialDate, todo?.startDate)) }
    var frequency by remember { mutableStateOf<TodoFrequency?>(null) }
    var canRepeat by remember(api) { mutableStateOf(false) }
    var discoveryError by remember(api) { mutableStateOf<String?>(null) }
    LaunchedEffect(api, todo) {
        if (todo == null) try {
            canRepeat = api.supports(MobileFeature.RECURRING_TODOS)
        } catch (exception: Exception) {
            discoveryError = exception.requestError("반복 기능을 확인하지 못했습니다", onUnauthorized)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(content, { if (it.length <= 255) content = it }, label = { Text("내용") }, enabled = !busy)
                if (todo == null) {
                    TodoDateFields(dates, busy, allowPeriod = true) {
                        dates = it
                        if (it.period) frequency = null
                    }
                    if (canRepeat && !dates.period) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (listOf(null) + TodoFrequency.entries).forEach { option ->
                                FilterChip(selected = frequency == option, enabled = !busy, onClick = { frequency = option },
                                    label = { Text(option?.label ?: "반복 안 함") })
                            }
                        }
                        if (frequency != null) Text("첫 마감일을 기준으로 반복합니다.", style = MaterialTheme.typography.bodySmall)
                    }
                    discoveryError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (dates.due != null) Text("마감일에 미완료 상태면 알림을 받습니다", style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
        confirmButton = {
            TextButton(enabled = !busy && content.isNotBlank() && dates.valid && (frequency == null || dates.due != null),
                onClick = { onSave(content, dates, frequency) }) { Text("저장") }
        },
    )
}

internal data class TodoDates(val due: String? = null, val start: String? = null, val period: Boolean = start != null) {
    val valid get() = !period || (start != null && due != null && start <= due)
    fun switchType() = if (period) TodoDates(due ?: start) else TodoDates(start = due, period = true)
}

@Composable
private fun TodoDateFields(dates: TodoDates, busy: Boolean, allowPeriod: Boolean, change: (TodoDates) -> Unit) {
    var pickStart by remember { mutableStateOf<Boolean?>(null) }
    if (allowPeriod) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!dates.period, { if (dates.period) change(dates.switchType()) }, { Text("하루") }, enabled = !busy)
            FilterChip(dates.period, { if (!dates.period) change(dates.switchType()) }, { Text("여러 날") }, enabled = !busy)
        }
    }
    if (dates.period) {
        TextButton(enabled = !busy, onClick = { pickStart = true }) { Text("시작일 · " + (dates.start ?: "선택")) }
    }
    TextButton(enabled = !busy, onClick = { pickStart = false }) {
        Text((if (dates.period) "종료일" else "마감일") + " · " + (dates.due ?: "선택"))
    }
    if (dates.start != null || dates.due != null) {
        TextButton(enabled = !busy, onClick = { change(TodoDates()) }) { Text("날짜 지우기") }
    }
    pickStart?.let { start ->
        TodoDatePicker(
            if (start) dates.start else dates.due, busy, null, onDismiss = { pickStart = null },
            clearLabel = "지우기", minDate = if (start) null else dates.start, maxDate = if (start) dates.due else null,
        ) { value ->
            change(if (start) dates.copy(start = value) else dates.copy(due = value))
            pickStart = null
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TodoDatePicker(
    date: String?, busy: Boolean, error: String?, onDismiss: () -> Unit, clearLabel: String = "마감일 지우기",
    minDate: String? = null, maxDate: String? = null, onSelect: (String?) -> Unit,
) {
    fun millis(value: String?) = value?.let { Instant.parseOrNull("${it}T00:00:00Z")?.toEpochMilliseconds() }
    val dates = remember(minDate, maxDate) {
        val range = (millis(minDate) ?: Long.MIN_VALUE)..(millis(maxDate) ?: Long.MAX_VALUE)
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in range
        }
    }
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = millis(date),
        initialDisplayedMonthMillis = millis(date ?: minDate ?: maxDate),
        selectableDates = dates,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = !busy && picker.selectedDateMillis != null, onClick = {
                picker.selectedDateMillis?.let { onSelect(Instant.fromEpochMilliseconds(it).toString().substringBefore('T')) }
            }) { Text("확인") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") }
            if (date != null) TextButton(enabled = !busy, onClick = { onSelect(null) }) { Text(clearLabel) }
        },
    ) {
        DatePicker(picker)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
    }
}
