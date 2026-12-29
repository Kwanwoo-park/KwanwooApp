package com.kwanwoo.app.feature.hub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

private enum class FeedPanel(val title: String) {
    CONTINUE("오늘 이어서 하기"), DISCOVER("인기·추천"), ACTIVITY("내 활동"),
}

@Composable
internal fun HubCard(api: KwanwooApi, owner: Long, revision: Int, expired: () -> Unit, open: suspend (HubItem) -> Unit) {
    var selected by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FeedPanel.entries.forEach { panel ->
                val active = selected == panel.name
                FilterChip(active, { selected = if (active) null else panel.name }, label = { Text(panel.title) })
            }
        }
        when (selected) {
            FeedPanel.CONTINUE.name -> HubContents(api, revision, expired, open)
            FeedPanel.DISCOVER.name -> FeedActivity(api, revision, false, expired, open)
            FeedPanel.ACTIVITY.name -> FeedActivity(api, revision, true, expired, open)
            else -> Unit
        }
    }
}

@Composable
internal fun HubContents(
    api: KwanwooApi, revision: Int, expired: () -> Unit, open: suspend (HubItem) -> Unit,
    query: String = "", filter: HubScope = HubScope.ALL,
) {
    val studio = MobileFeature.STUDIO.key in api.serverFeatures.collectAsState().value
    var layout by remember { mutableStateOf<HomeLayout?>(null) }
    var editing by remember { mutableStateOf<HomeLayout?>(null) }
    var partial by remember { mutableStateOf(false) }
    var sections by remember { mutableStateOf<List<HubSection>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(query, attempt, revision, filter, studio) {
        error = null
        loading = true
        try {
            val result = api.loadHub(query, filter)
            sections = result.sections
            partial = result.partial
            layout = result.layout
        } catch (e: Exception) {
            error = e.requestError("내 기록을 불러오지 못했어요", expired)
        } finally { loading = false }
    }
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (query.isBlank() && !loading && error == null && layout != null) {
            TextButton({ editing = layout }) { Text("순서·표시 설정") }
        }
        editing?.let { draft ->
            LayoutEditor(api, draft, expired, { editing = it }, { editing = null; attempt++ })
        }
        if (partial && !loading && error == null) FeatureError("일부 항목을 불러오지 못했습니다.") { attempt++ }
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            error != null -> FeatureError(error) { attempt++ }
            query.isBlank() && layout?.hidden?.size == HomeSection.entries.size ->
                Text("모든 항목이 숨겨져 있습니다. 설정에서 표시할 항목을 선택하세요.")
            sections.isEmpty() -> Text(if (query.isEmpty()) "이어서 할 작업이 없어요" else "일치하는 기록이 없어요")
            else -> HubSections(sections, expired, open)
        }
    }
}

@Composable
private fun LayoutEditor(api: KwanwooApi, draft: HomeLayout, expired: () -> Unit,
                         change: (HomeLayout?) -> Unit, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) change(null) },
        title = { Text("오늘 이어서 하기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                draft.order.forEachIndexed { index, id ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(id !in draft.hidden, { change(draft.toggle(id)) }, enabled = !busy)
                        Text(HomeSection.entries[id].title, Modifier.weight(1f))
                        TextButton({ change(draft.move(index, index - 1)) }, enabled = !busy && index > 0) { Text("위로") }
                        TextButton({ change(draft.move(index, index + 1)) },
                            enabled = !busy && index < draft.order.lastIndex) { Text("아래로") }
                    }
                }
                TextButton({ change(HomeLayout()) }, enabled = !busy) { Text("기본값") }
                error?.let { FeatureError(it) }
            }
        },
        dismissButton = { TextButton({ change(null) }, enabled = !busy) { Text("취소") } },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch {
                    try {
                        api.saveHomeLayout(draft)
                        saved()
                    } catch (e: Exception) {
                        error = e.requestError("홈 설정을 저장하지 못했습니다.", expired)
                    } finally { busy = false }
                }
            }, enabled = !busy) { Text("저장") }
        },
    )
}

@Composable
internal fun HubSections(sections: List<HubSection>, expired: () -> Unit, open: suspend (HubItem) -> Unit) {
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

    FeatureError(openError)
    if (opening) LinearProgressIndicator(Modifier.fillMaxWidth())
    sections.forEach { section ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                if (section.title.isNotEmpty()) Text(section.title, style = MaterialTheme.typography.titleMedium)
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
