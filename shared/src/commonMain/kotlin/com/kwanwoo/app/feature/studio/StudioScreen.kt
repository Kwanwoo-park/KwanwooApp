package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
    post: (Long) -> Unit,
    film: (Long, Int) -> Unit,
    roof: () -> Unit,
    watch: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val studio = remember(route) { Studio(api, scope, unauthorized, post, film, roof, watch) }
    val tabs = remember(admin) { StudioTab.menu(admin) }
    FeaturePage(
        "내 작업실",
        back,
        trailing = { TextButton(onClick = studio::refresh) { Text("새로고침") } },
    ) {
        Strip {
            for (tab in tabs) {
                FilterChip(
                    selected = route.tab == tab,
                    onClick = {
                        route.tab = tab
                        studio.message = ""
                    },
                    label = { Text(tab.label) },
                )
            }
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
        StudioTab.FOCUS -> Focus()
        StudioTab.POSTS -> Posts()
        StudioTab.NOTES -> Notes()
        StudioTab.ROOMS -> Rooms(route.room, route.target)
        StudioTab.MUTED -> Muted()
        StudioTab.REACTIONS -> Reactions(route)
        StudioTab.VIDEOS -> Videos()
        StudioTab.PLAYLISTS -> Playlists()
        StudioTab.ROOF -> Roof()
        StudioTab.OPS -> Ops()
        StudioTab.ANALYTICS -> Analytics()
    }
}
