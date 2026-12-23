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
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.feature.journal.CollectionScreen
import com.kwanwoo.app.feature.organizer.OrganizerPanel
import com.kwanwoo.app.feature.organizer.SupportScreen
import com.kwanwoo.app.feature.todo.TodoScreen
import com.kwanwoo.app.ui.RemotePanel
import com.kwanwoo.app.ui.rememberPanel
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
internal fun Input(name: String, value: String, multiline: Boolean = false, enabled: Boolean = true, set: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = set,
        enabled = enabled,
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
private fun WorkspaceTabs(tabs: List<StudioTab>, active: StudioTab, enabled: Boolean, choose: (StudioTab) -> Unit) {
    val sections = StudioSection.entries.filter { section -> tabs.any { it.section == section } }
    Row(Modifier.fillMaxWidth()) {
        sections.forEach { section ->
            val current = section == active.section
            Tab(current, { if (!current) choose(tabs.first { it.section == section }) },
                modifier = Modifier.weight(1f), enabled = enabled) {
                Text(section.label, Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.labelLarge)
                HorizontalDivider(thickness = 2.dp, color = if (current) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
    val items = tabs.filter {
        it.section != null && it.section == active.section && (it != StudioTab.TRASH || StudioTab.NOTES !in tabs)
    }
    if (items.size > 1) key(active.section) {
        val current = if (active == StudioTab.TRASH && StudioTab.NOTES in items) StudioTab.NOTES else active
        val scroll = rememberLazyListState(initialFirstVisibleItemIndex = items.indexOf(current))
        LazyRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), state = scroll,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(items, key = { it.name }) { item ->
                FilterChip(current == item, { choose(item) }, label = { Text(item.label) }, enabled = enabled)
            }
        }
    }
}

@Composable
internal fun StudioScreen(
    route: FeatureRoute.Studio,
    api: KwanwooApi,
    roomsChanged: () -> Unit,
    bookmarkRemoved: (Long) -> Unit,
    back: () -> Unit,
    unauthorized: () -> Unit,
    source: (String) -> Unit,
    external: (String) -> Unit,
    navigate: (FeatureRoute) -> Unit,
    film: (Long, Int) -> Unit,
    roof: () -> Unit,
    watch: () -> Unit,
    weekReview: () -> Unit,
) {
    if (route.tab == StudioTab.REPORTS) {
        SupportScreen(api, back, unauthorized, navigate)
        return
    }
    val scope = rememberCoroutineScope()
    val studio = remember(route) { Studio(api, scope, unauthorized, source, external, navigate, film, roof, watch) }
    val features by api.serverFeatures.collectAsState()
    val organizerEnabled = MobileFeature.ORGANIZER.key in features
    val studioEnabled = MobileFeature.STUDIO.key in features
    val projectsEnabled = MobileFeature.PROJECTS.key in features
    val activityEnabled = MobileFeature.ACTIVITY.key in features
    val storeEnabled = MobileFeature.TEMPLATE_STORE.key in features
    val tabs = remember(studioEnabled, organizerEnabled, projectsEnabled, activityEnabled, storeEnabled) {
        StudioTab.menu(studioEnabled, organizerEnabled, projectsEnabled, activityEnabled, storeEnabled)
    }
    val tab = when {
        route.tab in tabs || route.tab == StudioTab.REACTIONS && studioEnabled -> route.tab
        else -> tabs.firstOrNull()
    }
    val organizer = key(tab) { rememberPanel(api, unauthorized) }
    val available = !studio.busy && !organizer.busy
    var more by remember { mutableStateOf(false) }
    fun choose(next: StudioTab) {
        if (!available || tab == next) return
        studio.leave {
            if (next == StudioTab.REPORTS) {
                navigate(FeatureRoute.Studio(next))
                return@leave
            }
            route.tab = next
            studio.message = ""
            organizer.message = ""
        }
    }
    // The full editors own their own scroll container and back handling.
    if (tab == StudioTab.TASKS) {
        TodoScreen(api, back, weekReview, unauthorized, source, onFocus = { choose(StudioTab.FOCUS) },
            workspaceTabs = { enabled -> WorkspaceTabs(tabs, tab, available && enabled, ::choose) })
        return
    }
    if (tab == StudioTab.COLLECTION) {
        CollectionScreen(api, external, back, unauthorized) { WorkspaceTabs(tabs, tab, available, ::choose) }
        return
    }
    FeaturePage(
        "내 작업실",
        {
            if (available) studio.leave {
                if (tab == StudioTab.CHAT && route.room.isEmpty() && route.selectedRoom != null) {
                    route.selectedRoom = null
                } else if (tab == StudioTab.CHALLENGES && route.challengeKey.isNotEmpty()) {
                    route.challengeKey = ""
                } else if (tab == StudioTab.PROJECTS && route.project != null) {
                    route.project = null
                } else if (tab == StudioTab.TEMPLATES && route.templateKey.isNotEmpty()) {
                    route.templateKey = ""
                } else back()
            }
        },
        subtitle = tab?.takeIf { it.section == null }?.label,
        trailing = {
            Box {
                TextButton({ more = true }, enabled = available) { Text("더보기 ▾") }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text("새로고침") }, onClick = {
                        more = false
                        if (tab?.organizer == true || !studioEnabled || tab == StudioTab.ROOMS) organizer.reload()
                        if (studioEnabled && tab?.organizer == false) studio.refresh()
                    })
                    tabs.filter { it.section == null }.forEach { item ->
                        DropdownMenuItem(text = { Text(item.label) }, onClick = { more = false; choose(item) })
                    }
                }
            }
        },
    ) {
        if (tab == null) {
            Text("이 서버에서는 내 작업실을 사용할 수 없어요.", Modifier.padding(16.dp))
            return@FeaturePage
        }
        WorkspaceTabs(tabs, tab, available, ::choose)
        studio.pendingExit?.let { exit ->
            AlertDialog(onDismissRequest = { studio.pendingExit = null },
                title = { Text("저장하지 않은 내용을 버릴까요?") },
                confirmButton = { TextButton({ studio.pendingExit = null; exit() }) { Text("버리기") } },
                dismissButton = { TextButton({ studio.pendingExit = null }) { Text("계속 편집") } })
        }
        if (studio.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (studio.message.isNotEmpty()) {
            Text(studio.message, Modifier.padding(10.dp), color = MaterialTheme.colorScheme.primary)
        }
        key(tab) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (tab == StudioTab.NOTES && organizerEnabled) {
                    Action("메모 휴지통", available) { choose(StudioTab.TRASH) }
                }
                if (tab == StudioTab.TRASH && studioEnabled) {
                    Action("메모 목록", available) { choose(StudioTab.NOTES) }
                }
                if (tab.organizer || !studioEnabled) {
                    organizer.OrganizerPanel(tab, route, api, unauthorized, source, roomsChanged,
                        { navigate(FeatureRoute.QuickTodo(it)) }, bookmarkRemoved, studioEnabled)
                } else studio.TabContent(route, tab, organizer.takeIf { organizerEnabled })
            }
        }
    }
}

@Composable
private fun Studio.TabContent(route: FeatureRoute.Studio, tab: StudioTab, organizer: RemotePanel?) {
    when (tab) {
        StudioTab.ACTIVITY -> Activity(route)
        StudioTab.PROFILE -> EditProfile()
        StudioTab.CHALLENGES -> Challenges(route)
        StudioTab.STORE -> TemplateStore(route.target)
        StudioTab.PROJECTS -> Projects(route)
        StudioTab.TEMPLATES -> Templates(route)
        StudioTab.MONTH -> Month(route)
        StudioTab.TODAY -> Schedule(route, todayOnly = true)
        StudioTab.WEEK -> Schedule(route, todayOnly = false)
        StudioTab.TASKS, StudioTab.COLLECTION -> Unit
        StudioTab.ASSIGNED -> AssignedTasks()
        StudioTab.SAVED -> Saved()
        StudioTab.FOCUS -> Focus()
        StudioTab.POSTS -> Posts()
        StudioTab.NOTES -> Notes()
        StudioTab.ROOMS, StudioTab.ROOM_TASKS, StudioTab.ROOM_MANAGE, StudioTab.ROOM_FILES -> Rooms(route, organizer)
        StudioTab.MUTED -> Muted()
        StudioTab.REACTIONS -> Reactions(route)
        StudioTab.VIDEOS -> Videos()
        StudioTab.ROOF -> Roof()
        StudioTab.CHAT, StudioTab.FOLDERS, StudioTab.TRASH, StudioTab.QUIET, StudioTab.REPORTS -> Unit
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
