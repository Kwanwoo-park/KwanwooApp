package com.kwanwoo.app.feature.hub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

@Composable
internal fun HubCard(api: KwanwooApi, owner: Long, revision: Int, expired: () -> Unit, open: suspend (HubItem) -> Unit) {
    var expanded by rememberSaveable(owner) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text("오늘 이어서 하기 · 내 기록 검색", Modifier.weight(1f))
            Text(if (expanded) "접기" else "펼치기")
        }
        if (expanded) HubContents(api, revision, expired, open)
    }
}

@Composable
private fun HubContents(api: KwanwooApi, revision: Int, expired: () -> Unit, open: suspend (HubItem) -> Unit) {
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    var openError by remember { mutableStateOf<String?>(null) }

    fun select(item: HubItem) {
        if (opening) return
        opening = true
        openError = null
        scope.launch {
            try {
                open(item)
            } catch (error: Exception) {
                openError = error.requestError("선택한 기록을 열지 못했습니다", expired)
            } finally {
                opening = false
            }
        }
    }

    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val studio = MobileFeature.STUDIO.key in api.serverFeatures.collectAsState().value
    var filter by remember(studio) { mutableStateOf(HubScope.ALL) }
    var layout by remember { mutableStateOf<HubLayout?>(null) }
    var editing by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf(false) }
    var sections by remember { mutableStateOf<List<HubSection>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(query, attempt, revision, filter, studio) {
        error = null
        openError = null
        loading = true
        try {
            val result = api.loadHub(query, filter)
            sections = result.sections
            layout = result.layout
            partial = result.partial
        } catch (e: Exception) {
            error = e.requestError("내 기록을 불러오지 못했어요", expired)
        } finally { loading = false }
    }
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FeatureField(input, { input = it }, if (studio) "게시글, 대화, 내 기록 등 검색" else "저장한 글, 메모, 할 일 검색", 120, true)
        if (studio) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HubScope.entries.forEach { option ->
                FilterChip(filter == option, { filter = option; query = input.trim() }, { Text(option.label) })
            }
        }
        Row {
            Button(enabled = !opening, onClick = { query = input.trim(); attempt++ }) { Text("검색") }
            TextButton(enabled = !opening, onClick = { input = ""; query = ""; filter = HubScope.ALL; attempt++ }) { Text("오늘") }
            if (layout != null && !loading && query.isBlank()) TextButton(onClick = { editing = true }) { Text("홈 구성") }
        }
        if (editing) layout?.let { saved ->
            HomeSettings(api, saved, expired, { editing = false }) {
                editing = false
                attempt++
            }
        }
        if (partial && !loading && error == null) FeatureError("일부 항목을 불러오지 못했습니다.") { attempt++ }
        FeatureError(openError)
        if (opening) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            error != null -> FeatureError(error) { attempt++ }
            sections.isEmpty() -> Text(if (query.isEmpty()) "이어서 할 작업이 없어요" else "일치하는 기록이 없어요")
            else -> sections.forEach { section ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(section.title, style = MaterialTheme.typography.titleMedium)
                        section.items.forEach { item ->
                            TextButton(enabled = !opening, onClick = { select(item) }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(item.label)
                                    item.detail?.let { Text(it, maxLines = 2, style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSettings(api: KwanwooApi, initial: HubLayout, expired: () -> Unit, close: () -> Unit, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var draft by remember(initial) { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("홈 구성") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("표시할 항목을 선택하고 순서를 바꿔 주세요.")
                draft.order.forEachIndexed { index, id ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(id !in draft.hidden, { show ->
                            draft = draft.copy(hidden = if (show) draft.hidden - id else draft.hidden + id)
                        }, enabled = !busy)
                        Text(homeTitles[id], Modifier.weight(1f))
                        TextButton(enabled = !busy && index > 0, onClick = { draft = draft.move(index, -1) }) { Text("위") }
                        TextButton(enabled = !busy && index < draft.order.lastIndex, onClick = { draft = draft.move(index, 1) }) { Text("아래") }
                    }
                }
                FeatureError(error)
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        api.saveHomeLayout(draft)
                        saved()
                    } catch (e: Exception) {
                        error = e.requestError("홈 구성을 저장하지 못했어요.", expired)
                    } finally { busy = false }
                }
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("취소") } },
    )
}
