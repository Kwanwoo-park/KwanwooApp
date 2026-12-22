package com.kwanwoo.app.feature.organizer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.feature.studio.MonthAgenda
import com.kwanwoo.app.feature.studio.MonthControls
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.feature.studio.firstScheduleDay
import com.kwanwoo.app.feature.studio.monthDistance
import com.kwanwoo.app.feature.studio.shortDate
import io.ktor.client.call.body
import kotlinx.serialization.json.put

@Composable
internal fun SupportScreen(
    api: KwanwooApi, back: () -> Unit, unauthorized: () -> Unit, navigate: (FeatureRoute) -> Unit,
) {
    val features by api.serverFeatures.collectAsState()
    var history by remember { mutableStateOf(false) }
    FeaturePage("고객센터", back) {
        FeatureForm {
            Tile("일반 신고") {
                Text("게시글이나 댓글 등에서 신고할 대상을 선택해 주세요.")
                Action("신고 내역 · 금칙어 신청") { navigate(FeatureRoute.Reports) }
            }
            if (MobileFeature.BUG_REPORTS.key in features || MobileFeature.ORGANIZER.key in features) {
                Tile("버그 신고") {
                    if (MobileFeature.BUG_REPORTS.key in features) {
                        Action("버그 신고하기") { navigate(FeatureRoute.BugReport) }
                    }
                    if (MobileFeature.ORGANIZER.key in features) {
                        Action(if (history) "신고 내역 접기" else "내 버그 신고 내역") { history = !history }
                        if (history) with(rememberPanel(api, unauthorized)) {
                            Status()
                            Load("summary", { authorizedGet(ORGANIZER).body<OrganizerSummary>() }) { summary ->
                                if (summary.reports.isEmpty()) Text("접수된 버그 신고가 없습니다.")
                                summary.reports.forEach {
                                    HorizontalDivider()
                                    Text(it.title)
                                    Text(it.state + " · " + it.updated.shortDate())
                                    if (!it.build.isNullOrBlank()) Text("수정 버전 ${it.build}")
                                }
                            }
                        }
                    }
                }
            }
            Tile("이의제기") {
                Action("제재·상소 내역") { navigate(FeatureRoute.AppealHistory) }
            }
        }
    }
}

// Render inside the workspace. Older servers can supply the agenda without the studio API.
@Composable
internal fun RemotePanel.OrganizerPanel(
    tab: StudioTab, route: FeatureRoute.Studio, api: KwanwooApi, unauthorized: () -> Unit,
    open: (String) -> Unit, changed: () -> Unit, add: (String) -> Unit, bookmarkRemoved: (Long) -> Unit,
    studioEnabled: Boolean,
) {
    Status()
    if (tab == StudioTab.FOLDERS) {
        Folders(open, bookmarkRemoved)
        return
    }
    Load("summary", { authorizedGet(ORGANIZER).body<OrganizerSummary>() }) { summary ->
        when (tab) {
            StudioTab.MONTH -> Calendar(route, summary.today, open, add)
            StudioTab.CHAT -> Rooms(summary, route.selectedRoom, { route.selectedRoom = it }, open, changed, showPolls = !studioEnabled)
            StudioTab.TRASH -> TrashItems(summary.trash, api, unauthorized)
            StudioTab.QUIET -> QuietHours(summary.quiet)
            else -> Unit
        }
    }
}

@Composable
private fun RemotePanel.Calendar(route: FeatureRoute.Studio, today: String, open: (String) -> Unit, add: (String) -> Unit) {
    var offset by remember { mutableIntStateOf(monthDistance(today, route.calendarDay ?: today).coerceIn(-1199, 1199)) }
    var chosen by remember { mutableStateOf(route.calendarDay) }
    val month = monthAt(today, offset)
    MonthControls(offset) { offset = it; chosen = null }
    Load(month, { authorizedGet("$ORGANIZER/calendar/$month").body<List<Entry>>() }) { events ->
        val day = chosen?.takeIf { it.isBlank() || it.startsWith(month) } ?: firstScheduleDay(month, today, events)
        SideEffect { if (day.isNotBlank()) route.calendarDay = day }
        MonthAgenda(month, today, events, day, { chosen = it }, open, add)
    }
}

@Composable
private fun RemotePanel.Folders(open: (String) -> Unit, bookmarkRemoved: (Long) -> Unit) {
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
                    TextButton({ open("/board/view?id=${post.id}") }) {
                        post.thumbnailUrl?.takeIf { it.isNotBlank() }?.let {
                            AsyncImage(it.absoluteServerUrl(), "게시글 사진", Modifier.size(72.dp), contentScale = ContentScale.Crop)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(post.text.orEmpty().ifBlank { "게시글 열기" })
                    }
                    var editing by remember { mutableStateOf(false) }
                    if (editing) {
                        FeatureField(target, { target = it }, "폴더명 · 비우면 미분류", 40)
                        Strip {
                            Action("적용", !busy && target.trim() != post.folder.orEmpty()) {
                                submit("폴더를 변경했습니다.", { editing = false }) {
                                    organize("/bookmarks/${post.id}") { put("folder", target.trim()) }
                                }
                            }
                            TextButton({ target = post.folder.orEmpty(); editing = false }, enabled = !busy) { Text("취소") }
                        }
                    } else {
                        Text(post.folder.orEmpty().ifBlank { "미분류" }, style = MaterialTheme.typography.bodySmall)
                        Strip {
                            Action("폴더 이동", !busy) { editing = true }
                            TextButton({
                                submit("저장을 취소했습니다.", { bookmarkRemoved(post.id) }) {
                                    check(!setBookmark(post.id, false))
                                }
                            }, enabled = !busy) { Text("저장 취소") }
                        }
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
