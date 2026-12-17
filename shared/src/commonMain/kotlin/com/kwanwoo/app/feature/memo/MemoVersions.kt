package com.kwanwoo.app.feature.memo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureChoice
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.ui.requestError
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.launch

internal class MemoComparison(fields: MemoFields) {
    val local = MemoSnapshot(fields.normalizedTitle, fields.content)
    private var color = fields.color
    private val requests = mutableMapOf<MemoSnapshot, MemoRequest>()
    var entries by mutableStateOf(emptyList<MemoSnapshot>())
        private set

    fun load(data: MemoHistory) {
        color = data.current.color
        entries = listOf(MemoSnapshot(data.current.title, data.current.content)) + data.history
    }

    // Keep each copy's creation key until its response is confirmed.
    @OptIn(ExperimentalUuidApi::class)
    fun copyRequest(source: MemoSnapshot): MemoRequest = requests.getOrPut(source) {
        val key = Uuid.random().toString()
        MemoRequest(source.title, source.content, color, pinned = false, version = null, creationKey = key, operationKey = key)
    }

    fun label(index: Int): String {
        if (index == 0) return "현재 저장본"
        val item = entries[index]
        val date = item.savedAt?.take(16)?.replace('T', ' ') ?: "이전 기록 $index"
        return "$date · " + item.title.lineSequence().first().take(32)
    }
}

@Composable
internal fun MemoVersions(
    api: KwanwooApi, id: Long, fields: MemoFields, expired: () -> Unit, close: (Boolean) -> Unit,
) {
    val comparison = remember(id) { MemoComparison(fields) }
    val scope = rememberCoroutineScope()
    var selected by remember(id) { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var copying by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var copyError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id, attempt) {
        loading = true
        loadError = null
        try {
            comparison.load(api.memoHistory(id))
        } catch (error: Exception) {
            loadError = error.requestError("기록을 불러오지 못했습니다", expired)
        } finally {
            loading = false
        }
    }

    fun copy(source: MemoSnapshot) {
        if (copying || loading) return
        copying = true
        copyError = null
        scope.launch {
            try {
                api.createMemo(comparison.copyRequest(source), draft = false)
                close(true)
            } catch (error: Exception) {
                copyError = error.requestError("새 메모를 만들지 못했습니다", expired)
            } finally {
                copying = false
            }
        }
    }

    val saved = comparison.entries.getOrNull(selected)
    Dialog(onDismissRequest = { if (!copying) close(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.safeDrawingPadding().padding(16.dp).widthIn(max = 760.dp).fillMaxWidth()) {
            val wide = maxWidth >= 560.dp
            val height = (maxHeight * (if (wide) 0.38f else 0.24f)).coerceIn(96.dp, 360.dp)
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("변경 기록", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { close(false) }, enabled = !copying) { Text("닫기") }
                    }
                    if (loading || copying) LinearProgressIndicator(Modifier.fillMaxWidth())
                    FeatureError(loadError) { if (!copying) attempt++ }
                    if (saved != null) {
                        Text("서버 저장본과 이전 기록", style = MaterialTheme.typography.labelLarge)
                        FeatureChoice(comparison.label(selected), comparison.entries.indices.toList(), comparison::label, !copying) {
                            selected = it
                            copyError = null
                        }
                    }
                    if (wide && saved != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MemoPreview("선택한 기록", saved, height, Modifier.weight(1f))
                            MemoPreview("지금 작성한 내용", comparison.local, height, Modifier.weight(1f))
                        }
                    } else {
                        if (saved != null) MemoPreview("선택한 기록", saved, height)
                        MemoPreview("지금 작성한 내용", comparison.local, height)
                    }
                    FeatureError(copyError)
                    if (saved != null) Button(onClick = { copy(saved) }, enabled = !copying, modifier = Modifier.fillMaxWidth()) {
                        Text("선택한 기록으로 새 메모 만들기")
                    }
                    OutlinedButton(onClick = { copy(comparison.local) }, enabled = !copying && !loading, modifier = Modifier.fillMaxWidth()) {
                        Text("내 내용으로 새 메모 만들기")
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoPreview(label: String, item: MemoSnapshot, height: Dp, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            key(item) {
                SelectionContainer {
                    Text(
                        item.title + "\n\n" + item.content,
                        Modifier.fillMaxWidth().heightIn(max = height).verticalScroll(rememberScrollState()).padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
