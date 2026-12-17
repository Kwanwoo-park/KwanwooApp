package com.kwanwoo.app.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun FeaturePage(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    SystemBackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        AppHeader(
            title, subtitle,
            leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            trailing = trailing,
        )
        HorizontalDivider()
        content()
    }
}

@Composable
internal fun FeatureForm(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
internal fun FeatureError(message: String?, onRetry: (() -> Unit)? = null) {
    if (message != null) {
        Text(message, color = MaterialTheme.colorScheme.error)
        if (onRetry != null) TextButton(onClick = onRetry) { Text("다시 시도") }
    }
}

@Composable
internal fun FeatureField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    limit: Int,
    enabled: Boolean = true,
    multiline: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= limit) onChange(it) },
        label = { Text(label) },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        singleLine = !multiline,
        minLines = if (multiline) 4 else 1,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
    )
}

@Composable
internal fun <T> FeatureChoice(
    label: String,
    options: List<T>,
    optionLabel: (T) -> String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text(label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(optionLabel(option)) }, onClick = {
                    expanded = false
                    onSelect(option)
                })
            }
        }
    }
}

internal data class FeatureItems<T>(val entries: List<T>, val nextPage: Int?)

internal class FeaturePagerState<T>(
    val listState: LazyListState = LazyListState(),
    initialItems: FeatureItems<T> = FeatureItems(emptyList(), 0),
    loadImmediately: Boolean = true,
) {
    class Request(val page: Int)

    private val records = mutableStateListOf<T>().apply { addAll(initialItems.entries) }
    val entries: List<T> get() = records
    var nextPage by mutableStateOf(initialItems.nextPage.takeUnless { loadImmediately })
        private set
    var request by mutableStateOf(initialItems.nextPage?.takeIf { loadImmediately }?.let(::Request))
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val loading: Boolean get() = request != null && error == null

    fun loadMore() {
        if (request == null) request = nextPage?.let(::Request)
    }

    fun retry() {
        val failedRequest = request ?: return
        if (error == null) return
        error = null
        request = Request(failedRequest.page)
    }

    fun updateFirst(matches: (T) -> Boolean, change: (T) -> T) {
        val index = records.indexOfFirst(matches)
        if (index >= 0) records[index] = change(records[index])
    }

    fun removeAll(matches: (T) -> Boolean) { records.removeAll(matches) }

    suspend fun load(
        pending: Request,
        key: (T) -> Any,
        onUnauthorized: () -> Unit,
        fetch: suspend (Int) -> FeatureItems<T>,
    ): Boolean {
        if (request !== pending) return false
        error = null
        val result = try {
            fetch(pending.page)
        } catch (exception: Exception) {
            currentCoroutineContext().ensureActive()
            if (request === pending) error = exception.requestError("목록을 불러오지 못했습니다", onUnauthorized)
            return false
        }
        currentCoroutineContext().ensureActive()
        if (request !== pending) return false
        val loadedKeys = records.mapTo(mutableSetOf(), key)
        records.addAll(result.entries.filter { loadedKeys.add(key(it)) })
        nextPage = result.nextPage?.takeIf { it > pending.page }
        request = null
        return true
    }
}

@Composable
internal fun <T> FeaturePager(
    state: FeaturePagerState<T>,
    emptyMessage: String,
    onUnauthorized: () -> Unit,
    key: (T) -> Any,
    load: suspend (Int) -> FeatureItems<T>,
    onLoaded: ((List<T>) -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    val pending = state.request
    LaunchedEffect(state, pending) {
        if (pending != null && state.load(pending, key, onUnauthorized, load)) {
            onLoaded?.invoke(state.entries.toList())
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = state.listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(state.entries, key = key) { itemContent(it) }
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.error != null) item { FeatureError(state.error, state::retry) }
        if (!state.loading && state.error == null && state.entries.isEmpty()) item { Text(emptyMessage) }
        if (!state.loading && state.error == null && state.nextPage != null) item {
            TextButton(onClick = state::loadMore) { Text("더 보기") }
        }
    }
}

@Composable
internal fun ConfirmAction(
    title: String,
    message: String? = null,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onUnauthorized: () -> Unit,
    action: suspend () -> Unit,
    onSuccess: () -> Unit,
    onUnconfirmed: (() -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content?.invoke()
                message?.let { Text(it) }
                FeatureError(error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (!busy) scope.launch {
                    busy = true
                    error = null
                    try {
                        action()
                        onSuccess()
                    } catch (exception: Exception) {
                        val message = exception.requestError("요청을 완료하지 못했습니다", onUnauthorized)
                        val status = (exception as? ApiException)?.statusCode
                        if (onUnconfirmed != null && (status == null || status >= 500)) onUnconfirmed()
                        else error = message
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "처리 중…" else confirmLabel) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
internal fun PreferenceSwitch(
    label: String,
    checked: Boolean?,
    enabled: Boolean,
    onText: String = "켜짐",
    offText: String = "꺼짐",
    onChange: (Boolean) -> Unit,
) {
    val interactive = enabled && checked != null
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(
            value = checked == true, enabled = interactive, role = Role.Switch, onValueChange = onChange,
        ).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                when (checked) { true -> onText; false -> offText; null -> "상태 미확인" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked == true, onCheckedChange = null, enabled = interactive)
    }
}
