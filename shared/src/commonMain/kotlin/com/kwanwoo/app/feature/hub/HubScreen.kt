package com.kwanwoo.app.feature.hub

import androidx.compose.foundation.horizontalScroll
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
        } catch (e: Exception) {
            error = e.requestError("내 기록을 불러오지 못했어요", expired)
        } finally { loading = false }
    }
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (partial && !loading && error == null) FeatureError("일부 항목을 불러오지 못했습니다.") { attempt++ }
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            error != null -> FeatureError(error) { attempt++ }
            sections.isEmpty() -> Text(if (query.isEmpty()) "이어서 할 작업이 없어요" else "일치하는 기록이 없어요")
            else -> HubSections(sections, expired, open)
        }
    }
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
