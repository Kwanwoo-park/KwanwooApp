package com.kwanwoo.app.feature.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    var sections by remember { mutableStateOf<List<HubSection>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(query, attempt, revision) {
        error = null
        openError = null
        loading = true
        try {
            sections = api.loadHub(query)
        } catch (e: Exception) {
            error = e.requestError("내 기록을 불러오지 못했어요", expired)
        } finally { loading = false }
    }
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FeatureField(input, { input = it }, "저장한 글, 메모, 할 일 검색", 120, true)
        Row {
            Button(enabled = !opening, onClick = { query = input.trim(); attempt++ }) { Text("검색") }
            TextButton(enabled = !opening, onClick = { input = ""; query = ""; attempt++ }) { Text("오늘") }
        }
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
