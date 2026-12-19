package com.kwanwoo.app.feature.organizer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.feature.studio.MonthGrid
import com.kwanwoo.app.feature.studio.shortDate
import com.kwanwoo.app.feature.chat.RoomPreference
import com.kwanwoo.app.feature.todo.TodoDatePicker
import io.ktor.client.call.body
import kotlinx.serialization.json.put

private enum class Tab(val label: String) {
    CALENDAR("캘린더"), ROOMS("채팅 관리"), FOLDERS("저장 폴더"), TRASH("메모 휴지통"), QUIET("방해 금지"), REPORTS("내 버그 신고"),
}

@Composable
internal fun OrganizerScreen(
    route: FeatureRoute.Organizer, api: KwanwooApi, back: () -> Unit, unauthorized: () -> Unit,
    open: (String) -> Unit, changed: () -> Unit,
) {
    val panel = rememberPanel(api, unauthorized)
    var tab by remember { mutableStateOf(if (route.rooms) Tab.ROOMS else Tab.CALENDAR) }
    var room by remember { mutableStateOf(route.roomId) }
    FeaturePage("일정과 보관함", {
        if (!panel.busy) {
            if (room != null && route.roomId == null) room = null else back()
        }
    }, trailing = { TextButton(panel::reload) { Text("새로고침") } }) {
        Strip {
            Spacer(Modifier.width(8.dp))
            Tab.entries.forEach { item ->
                FilterChip(tab == item, {
                    room = null
                    tab = item
                    panel.message = ""
                }, label = { Text(item.label) }, enabled = !panel.busy)
            }
        }
        panel.Status()
        key(tab, room) {
            FeatureForm {
                if (tab == Tab.FOLDERS) panel.Folders(open)
                else panel.Load("summary", { authorizedGet(ORGANIZER).body<OrganizerSummary>() }) { summary ->
                    when (tab) {
                        Tab.CALENDAR -> panel.Calendar(summary.today, open)
                        Tab.ROOMS -> panel.Rooms(summary, room, { room = it }, open, changed)
                        Tab.TRASH -> panel.TrashItems(summary.trash, api, unauthorized)
                        Tab.QUIET -> panel.QuietHours(summary.quiet)
                        Tab.REPORTS -> {
                            if (summary.reports.isEmpty()) Text("접수된 버그 신고가 없습니다.")
                            summary.reports.forEach {
                                Tile(it.title) {
                                    Text(it.state + " · " + it.updated.shortDate())
                                    if (!it.build.isNullOrBlank()) Text("수정 버전 ${it.build}")
                                }
                            }
                        }
                        Tab.FOLDERS -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun RemotePanel.Calendar(today: String, open: (String) -> Unit) {
    var offset by remember { mutableIntStateOf(0) }
    val month = monthAt(today, offset)
    var chosen by remember(month) { mutableStateOf("") }
    Strip {
        Action("이전 달", offset > -1199) { offset-- }
        Action(month) { offset = 0; chosen = today }
        Action("다음 달", offset < 1199) { offset++ }
    }
    Load(month, { authorizedGet("$ORGANIZER/calendar/$month").body<List<Entry>>() }) { events ->
        val days = events.groupBy { it.day }
        MonthGrid(month, days.mapValues { it.value.size }, chosen) { chosen = it }
        val visible = if (chosen.isBlank()) days else days.filterKeys { it == chosen }
        if (visible.isEmpty()) Text("등록된 일정이 없습니다.")
        for ((day, entries) in visible) Tile(day) {
            entries.forEach { entry ->
                val label = entry.kind + " · " + entry.title
                if (entry.link.isNullOrBlank()) Text(label)
                else TextButton({ open(entry.link) }) { Text(label) }
            }
        }
    }
}

@Composable
private fun RemotePanel.Folders(open: (String) -> Unit) {
    var selected by remember { mutableStateOf<String?>(null) }
    Load("folders", { authorizedGet("$ORGANIZER/bookmarks").body<List<SavedPost>>() }) { posts ->
        if (posts.isEmpty()) Text("저장한 게시글이 없습니다.")
        val names = posts.map { it.folder.orEmpty() }.distinct()
        val filter = selected?.takeIf { it in names }
        Strip {
            FilterChip(filter == null, { selected = null }, label = { Text("전체") })
            names.forEach { name ->
                FilterChip(filter == name, { selected = name }, label = { Text(name.ifBlank { "미분류" }) })
            }
        }
        posts.filter { filter == null || it.folder.orEmpty() == filter }.forEach { post ->
            key(post.id) {
                var target by remember(post.folder) { mutableStateOf(post.folder.orEmpty()) }
                Tile(post.author) {
                    TextButton({ open("/board/view?id=${post.id}") }) { Text(post.text.orEmpty().ifBlank { "게시글 열기" }) }
                    FeatureField(target, { target = it }, "폴더명 · 비우면 미분류", 40)
                    Action("폴더 이동", !busy && target.trim() != post.folder.orEmpty()) {
                        submit("폴더를 변경했습니다.") { organize("/bookmarks/${post.id}") { put("folder", target.trim()) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemotePanel.TrashItems(items: List<Trash>, api: KwanwooApi, unauthorized: () -> Unit) {
    if (items.isEmpty()) Text("휴지통이 비어 있습니다.")
    items.forEach { item ->
        key(item.id) {
            var erase by remember { mutableStateOf(false) }
            Tile(item.title) {
                Text(item.excerpt.orEmpty())
                Text("${item.expires.shortDate()} 자동 삭제", style = MaterialTheme.typography.bodySmall)
                Strip {
                    Action("복원", !busy) { submit("메모를 복원했습니다.") { organize("/trash/${item.id}/restore") } }
                    TextButton({ erase = true }, enabled = !busy) { Text("영구 삭제", color = MaterialTheme.colorScheme.error) }
                }
            }
            if (erase) ConfirmAction("메모를 영구 삭제할까요?", "삭제 후에는 복원할 수 없습니다.", "영구 삭제",
                { erase = false }, unauthorized, action = { api.organize("/trash/${item.id}/erase") }, onSuccess = {
                    erase = false
                    reload()
                })
        }
    }
}

@Composable
private fun RemotePanel.QuietHours(quiet: Quiet) {
    var start by remember(quiet.start) { mutableStateOf(quiet.start ?: "22:00") }
    var end by remember(quiet.end) { mutableStateOf(quiet.end ?: "07:00") }
    Tile(if (quiet.start == null) "사용 안 함" else "${quiet.start} ~ ${quiet.end}") {
        Text("한국 시간 기준입니다. 자정을 넘는 구간도 지정할 수 있습니다.")
        FeatureField(start, { start = it }, "시작 시각 · 22:00", 5)
        FeatureField(end, { end = it }, "종료 시각 · 07:00", 5)
        Strip {
            Action("적용", !busy && validTime(start) && validTime(end) && start != end) {
                submit("방해 금지 시간을 저장했습니다.") {
                    organize("/quiet") { put("start", start); put("end", end) }
                }
            }
            Action("해제", !busy && quiet.start != null) { submit("방해 금지를 해제했습니다.") { organize("/quiet") } }
        }
    }
}
