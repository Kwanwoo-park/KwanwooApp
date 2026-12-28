package com.kwanwoo.app.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.ui.model.Screen

internal enum class MobileDestination(val label: String, val icon: ImageVector, val screen: Screen? = null) {
    HOME("홈", Icons.Outlined.Home, Screen.Feed),
    CHAT("채팅", Icons.Outlined.ChatBubbleOutline, Screen.Chats),
    WRITE("글쓰기", Icons.Outlined.Edit, Screen.Write),
    ALERTS("알림", Icons.Outlined.Notifications, Screen.Notifications),
    MORE("더보기", Icons.Outlined.MoreHoriz),
    RECORDS("내 기록", Icons.Outlined.Book),
    MEMOS("메모", Icons.AutoMirrored.Outlined.StickyNote2, Screen.Memos),
    SEARCH("통합 검색", Icons.Outlined.Search, Screen.Search),
    VIDEOS("추천 영상", Icons.Outlined.PlayCircleOutline),
    ALLEY("골목 끝", Icons.Outlined.SportsEsports),
    STUDIO("내 작업실", Icons.Outlined.Dashboard),
    TODOS("할 일", Icons.Outlined.CheckBox, Screen.Todos),
    DIARY("일기", Icons.AutoMirrored.Outlined.MenuBook),
    WEEKLY("주간 회고", Icons.Outlined.ViewWeek),
    MONTHLY("월간 회고", Icons.Outlined.CalendarMonth),
    PROFILE("내 정보", Icons.Outlined.Person, Screen.Profile),
    SETTINGS("설정", Icons.Outlined.Settings);

    companion object {
        val primary = listOf(HOME, CHAT, WRITE, ALERTS, MORE)

        fun selected(screen: Screen) = when (screen) {
            Screen.ChatRoom -> CHAT
            else -> primary.firstOrNull { it.screen == screen } ?: MORE
        }

        fun records(signedIn: Boolean, monthly: Boolean) = buildList {
            add(MEMOS)
            if (signedIn) {
                add(DIARY)
                add(WEEKLY)
                if (monthly) add(MONTHLY)
            }
        }

        fun shortcuts(videos: Boolean, studio: Boolean) = buildList {
            add(RECORDS)
            add(SEARCH)
            if (videos) add(VIDEOS)
            add(ALLEY)
            if (studio) add(STUDIO)
            add(TODOS)
            add(PROFILE)
            add(SETTINGS)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BottomNavigation(
    current: Screen,
    unreadNotifications: Int,
    shortcuts: List<MobileDestination>,
    records: List<MobileDestination>,
    profileName: String,
    profileUrl: String?,
    sidebar: Boolean = false,
    onSelect: (MobileDestination) -> Unit,
) {
    if (sidebar) {
        val destinations = MobileDestination.primary.dropLast(1) + shortcuts.flatMap {
            if (it == MobileDestination.RECORDS) records else listOf(it)
        }
        Surface(Modifier.width(190.dp).fillMaxHeight()) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Kwanwoo APP", Modifier.padding(14.dp), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary)
                destinations.forEach { item ->
                    NavigationDrawerItem(
                        label = { Text(item.label) },
                        icon = {
                            if (item == MobileDestination.PROFILE && profileName.isNotBlank()) {
                                Avatar(profileName, Modifier.size(26.dp), profileUrl)
                            } else Icon(item.icon, null)
                        },
                        selected = current == item.screen || (current == Screen.ChatRoom && item == MobileDestination.CHAT),
                        onClick = { onSelect(item) },
                        badge = if (item == MobileDestination.ALERTS && unreadNotifications > 0) ({
                            Text(unreadNotifications.toString(), color = MaterialTheme.colorScheme.error)
                        }) else null,
                    )
                }
            }
        }
        return
    }
    var expanded by remember(current) { mutableStateOf(false) }
    val selected = if (expanded) MobileDestination.MORE else MobileDestination.selected(current)
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        MobileDestination.primary.forEach { item ->
            val unread = item == MobileDestination.ALERTS && unreadNotifications > 0
            NavigationBarItem(
                selected = selected == item,
                onClick = { if (item == MobileDestination.MORE) expanded = true else onSelect(item) },
                icon = {
                    BadgedBox(badge = {
                        if (unread) Badge {
                            Text(if (unreadNotifications > 99) "99+" else unreadNotifications.toString())
                        }
                    }) {
                        Icon(item.icon, contentDescription = null, modifier = Modifier.size(26.dp))
                    }
                },
                label = { Text(item.label) },
                modifier = Modifier.semantics {
                    if (unread) contentDescription = "미확인 알림 ${unreadNotifications}개"
                },
            )
        }
    }
    if (expanded) {
        var showRecords by remember { mutableStateOf(false) }
        val choices = if (showRecords) records else shortcuts
        ModalBottomSheet(onDismissRequest = { expanded = false }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showRecords) IconButton(onClick = { showRecords = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "더보기로 돌아가기")
                    }
                    Text(if (showRecords) "내 기록" else "더보기", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { expanded = false }) { Icon(Icons.Outlined.Close, "닫기") }
                }
                val columns = (choices.size + 1) / 2
                choices.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { item ->
                            Surface(
                                onClick = {
                                    if (item == MobileDestination.RECORDS) showRecords = true
                                    else {
                                        expanded = false
                                        onSelect(item)
                                    }
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 84.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(
                                    Modifier.padding(horizontal = 3.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                                ) {
                                    if (item == MobileDestination.PROFILE && profileName.isNotBlank()) {
                                        Avatar(profileName, Modifier.size(28.dp), profileUrl)
                                    } else {
                                        Icon(item.icon, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(item.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
