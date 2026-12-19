package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeaturePage

@Composable
internal fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
internal fun Tile(title: String, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun Input(name: String, value: String, multiline: Boolean = false, set: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = set,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(name) },
        singleLine = !multiline,
        minLines = if (multiline) 4 else 1,
        maxLines = if (multiline) 12 else 1,
    )
}

@Composable
internal fun Action(text: String, enabled: Boolean = true, run: () -> Unit) {
    OutlinedButton(onClick = run, enabled = enabled) { Text(text) }
}

@Composable
internal fun StudioScreen(
    route: FeatureRoute.Studio,
    api: KwanwooApi,
    admin: Boolean,
    back: () -> Unit,
    unauthorized: () -> Unit,
    source: (String) -> Unit,
    external: (String) -> Unit,
    navigate: (FeatureRoute) -> Unit,
    film: (Long, Int) -> Unit,
    roof: () -> Unit,
    watch: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val studio = remember(route) { Studio(api, scope, unauthorized, source, external, navigate, film, roof, watch) }
    val tabs = remember(admin) { StudioTab.menu(admin) }
    val tabScroll = rememberLazyListState(initialFirstVisibleItemIndex = tabs.indexOf(route.tab).coerceAtLeast(0))
    FeaturePage(
        "내 작업실",
        { studio.leave(back) },
        trailing = { TextButton(onClick = studio::refresh) { Text("새로고침") } },
    ) {
        LazyRow(state = tabScroll, contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(tabs, key = { it.name }) { tab ->
                FilterChip(
                    selected = route.tab == tab,
                    onClick = {
                        if (tab != route.tab) studio.leave {
                            route.tab = tab
                            studio.message = ""
                        }
                    },
                    label = { Text(tab.label) },
                )
            }
        }
        studio.pendingExit?.let { exit ->
            AlertDialog(onDismissRequest = { studio.pendingExit = null },
                title = { Text("저장하지 않은 메모 내용을 버릴까요?") },
                confirmButton = { TextButton({ studio.pendingExit = null; exit() }) { Text("버리기") } },
                dismissButton = { TextButton({ studio.pendingExit = null }) { Text("계속 편집") } })
        }
        if (studio.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (studio.message.isNotEmpty()) {
            Text(studio.message, Modifier.padding(10.dp), color = MaterialTheme.colorScheme.primary)
        }
        key(route.tab) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                studio.TabContent(route, admin)
            }
        }
    }
}

@Composable
private fun Studio.TabContent(route: FeatureRoute.Studio, admin: Boolean) {
    val tab = route.tab
    if (tab.adminOnly && !admin) return
    when (tab) {
        StudioTab.MONTH -> Month()
        StudioTab.TODAY -> Schedule(todayOnly = true)
        StudioTab.WEEK -> Schedule(todayOnly = false)
        StudioTab.TASKS -> MyTasks()
        StudioTab.SAVED -> Saved()
        StudioTab.FOCUS -> Focus()
        StudioTab.POSTS -> Posts()
        StudioTab.NOTES -> Notes()
        StudioTab.ROOMS -> Rooms(route.room, route.target)
        StudioTab.MUTED -> Muted()
        StudioTab.REACTIONS -> Reactions(route)
        StudioTab.VIDEOS -> Videos()
        StudioTab.PLAYLISTS -> Playlists()
        StudioTab.ROOF -> Roof()
        StudioTab.OPS -> Ops(route.target)
        StudioTab.ANALYTICS -> Analytics()
    }
}

@Composable
internal fun ConfirmAction(label: String, question: String, enabled: Boolean, onConfirm: () -> Unit) {
    var visible by remember(question) { mutableStateOf(false) }
    Action(label, enabled) { visible = true }
    if (visible) AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(question) },
        confirmButton = { TextButton({ visible = false; onConfirm() }, enabled = enabled) { Text(label) } },
        dismissButton = { TextButton({ visible = false }) { Text("취소") } },
    )
}

@Composable
internal fun PageControls(page: Int, hasMore: Boolean, select: (Int) -> Unit) {
    if (page == 0 && !hasMore) return
    Strip {
        Action("이전", page > 0) { select(page - 1) }
        Text("${page + 1}쪽", Modifier.padding(12.dp))
        Action("다음", hasMore && page < 9999) { select(page + 1) }
    }
}
