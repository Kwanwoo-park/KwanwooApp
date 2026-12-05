package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.ApiException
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
    )
}

internal data class FeatureItems<T>(val entries: List<T>, val nextPage: Int?)

@Composable
internal fun <T> FeaturePager(
    source: Any?,
    emptyMessage: String,
    onUnauthorized: () -> Unit,
    key: (T) -> Any,
    load: suspend (Int) -> FeatureItems<T>,
    onLoaded: ((List<T>) -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    val entries = remember(source) { mutableStateListOf<T>() }
    var page by remember(source) { mutableIntStateOf(0) }
    var retry by remember(source) { mutableIntStateOf(0) }
    var next by remember(source) { mutableStateOf<Int?>(null) }
    var loading by remember(source) { mutableStateOf(true) }
    var error by remember(source) { mutableStateOf<String?>(null) }
    LaunchedEffect(source, page, retry) {
        loading = true
        error = null
        try {
            val result = load(page)
            val loadedKeys = entries.mapTo(mutableSetOf(), key)
            entries.addAll(result.entries.filter { loadedKeys.add(key(it)) })
            onLoaded?.invoke(entries.toList())
            next = result.nextPage?.takeIf { it > page }
        } catch (exception: Exception) {
            error = exception.requestError("목록을 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(entries, key = key) { itemContent(it) }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (error != null) item { FeatureError(error) { retry++ } }
        if (!loading && error == null && entries.isEmpty()) item { Text(emptyMessage) }
        if (!loading && error == null && next != null) item {
            TextButton(onClick = { next?.let { page = it } }) { Text("더 보기") }
        }
    }
}

@Composable
internal fun ConfirmFeatureAction(
    title: String,
    message: String? = null,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onUnauthorized: () -> Unit,
    action: suspend () -> Unit,
    onSuccess: () -> Unit,
    onUnconfirmed: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
