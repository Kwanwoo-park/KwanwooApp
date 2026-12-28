package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.feature.account.PaymentPage
import com.kwanwoo.app.feature.organizer.MeetingPolls
import com.kwanwoo.app.ui.RemotePanel
import kotlinx.serialization.json.*

@Composable
internal fun Studio.Rooms(route: FeatureRoute.Studio, organizer: RemotePanel?) {
    Load("/rooms", allowEmpty = true) { rooms ->
        val choices = rooms.jsonArray.map { it.jsonObject }
        if (choices.isEmpty()) {
            Text("참여 중인 채팅방이 없어요.")
            return@Load
        }
        val room = route.selectedRoom ?: choices.first().str("id")
        val selected = choices.firstOrNull { it.str("id") == room }
        SideEffect { if (route.selectedRoom == null) route.selectedRoom = room }
        var expanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton({ expanded = true }, enabled = !busy && organizer?.busy != true) {
                Text((selected?.str("name") ?: "채팅방 선택") + " ▾")
            }
            DropdownMenu(expanded, { expanded = false }) {
                choices.forEach { item ->
                    DropdownMenuItem(text = { Text(item.str("name")) }, onClick = {
                        expanded = false
                        route.selectedRoom = item.str("id")
                    })
                }
            }
        }
        if (selected == null) Text("더 이상 참여 중인 방이 아닙니다. 다른 방을 선택해 주세요.")
        else key(room) {
            if (route.tab == StudioTab.ROOMS) organizer?.MeetingPolls(room, ::refresh)
            Room(room, route.tab, route.target.takeIf { room == route.room }.orEmpty())
        }
    }
}

@Composable
private fun Studio.Room(room: String, section: StudioTab, target: String) {
    val path = "/rooms/" + room.encoded()
    val meetingId = target.substringAfter("MEETING/", "").toLongOrNull()
    if (section == StudioTab.ROOM_FILES) {
        Resources(room)
        return
    }
    Load(path) { result ->
        val data = result.jsonObject
        when (section) {
            StudioTab.ROOM_MANAGE -> ManageRoom(room, path, data)
            StudioTab.ROOM_TASKS -> {
                val tasks = data.list("tasks")
                val selected = tasks.firstOrNull { target == "TASK/" + it.str("id") }
                if (target.startsWith("TASK/") && selected == null) Text("해당 할 일이 없습니다.")
                if (selected != null) Task(room, data, selected, "배정된 할 일 · ")
                var adding by remember { mutableStateOf(false) }
                if (adding) {
                    Tile("그룹 할 일 배정") { TaskEditor(room, data) { adding = false } }
                } else Action("새 그룹 할 일", !busy) { adding = true }
                tasks.filter { it != selected }.forEach { task ->
                    key(task.num("id")) { Task(room, data, task) }
                }
            }
            StudioTab.ROOMS -> {
                var page by remember { mutableIntStateOf(0) }
                if (meetingId != null && page == 0) Load("$path/meetings/$meetingId") {
                    Meeting(room, data, it.jsonObject, initialOpen = true)
                }
                Load("$path/meetings?page=$page", allowEmpty = true) { list ->
                    val cards = list.jsonArray.map { it.jsonObject }
                    cards.filterNot { page == 0 && it.num("id") == meetingId }.forEach { card ->
                        key(card.num("id")) { Meeting(room, data, card) }
                    }
                    if (cards.isEmpty()) Text("이 페이지에 모임이 없어요.")
                    PageControls(page, cards.size == 10) { page = it }
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun Studio.ManageRoom(room: String, path: String, data: JsonObject) {
    Tile("방장 공지") {
        var notice by remember(data.str("announcement")) { mutableStateOf(data.str("announcement")) }
        if (data.flag("host")) {
            Input("내용을 지우면 해제", notice) { notice = it.take(500) }
            Action("공지 저장", !busy) { change("$path/notice", data = buildJsonObject { put("body", notice) }) }
        } else Text(notice.ifEmpty { "아직 공지가 없어요." })
    }
    val members = data.list("members")
    val host = data.num("hostId")
    val deputy = data.num("deputyId")
    if (host > 0 || data.flag("canDelegate")) Tile("방 권한") {
        fun name(id: Long) = members.find { it.num("id") == id }?.str("name") ?: "없음"
        Text("방장 ${name(host)} · 부방장 ${name(deputy)}")
        if (data.flag("canDelegate")) {
            var person by remember(host, deputy, members) { mutableLongStateOf(0) }
            MemberPicker(members.filterNot { it.num("id") == host }, person) { person = it }
            fun role(value: String, id: Long?) = change("$path/roles", data = buildJsonObject {
                put("role", value)
                put("member", id)
            })
            Strip {
                ConfirmAction("방장 위임", "${name(person)}님에게 방장 권한을 넘길까요?", person > 0 && !busy) {
                    role("HOST", person)
                }
                Action("부방장 지정", !busy && person > 0 && person != deputy) { role("DEPUTY", person) }
                if (deputy > 0) ConfirmAction("부방장 해제", "${name(deputy)}님의 부방장 권한을 해제할까요?", !busy) {
                    role("DEPUTY", null)
                }
            }
        }
    }
    data.list("pins").forEach { p ->
        Tile("고정한 메시지") {
            Text(p.str("text"))
            Strip {
                Action("원문 보기") { openMessage(room, p.str("id")) }
                Action("고정 해제") { change("/pins/${p.str("id").encoded()}?pinned=false") }
            }
        }
    }
}

@Composable
internal fun MemberPicker(members: List<JsonObject>, selected: Long, select: (Long) -> Unit) {
    Strip {
        for (m in members) FilterChip(selected == m.num("id"), { select(m.num("id")) }, { Text(m.str("name")) })
    }
}

private val answers = mapOf("YES" to "참석", "NO" to "불참", "MAYBE" to "미정")

@Composable
private fun Studio.Meeting(room: String, data: JsonObject, card: JsonObject, initialOpen: Boolean = false) {
    val id = card.num("id")
    val path = "/rooms/${room.encoded()}/meetings/$id"
    val manager = card.flag("manager")
    Tile(card.str("title")) {
        val time = card.str("at").shortDate()
        val replies = card.list("replies")
        val mine = replies.firstOrNull { it.flag("mine") }?.str("answer")
        var editing by remember(id) { mutableStateOf(false) }
        var expanded by remember(id) { mutableStateOf(initialOpen) }
        Text("$time · 한국 시간 · " + (mine?.let { answers[it] } ?: "응답 전"))
        if (!editing) TextButton({ expanded = !expanded }) {
            Text(if (expanded) "접기" else "참석 · 회의록 보기")
        }
        if (!expanded) return@Tile
        if (replies.isNotEmpty()) Text(replies.joinToString(" · ") { it.str("name") + " " + (answers[it.str("answer")] ?: "미응답") })
        Strip {
            answers.forEach { (answer, label) ->
                FilterChip(replies.any { it.flag("mine") && it.str("answer") == answer },
                    { change("$path/attendance?answer=$answer") }, { Text(label) }, enabled = !busy)
            }
        }
        if (!editing) {
            Action("참석자와 더치페이") { navigate(FeatureRoute.Payments(PaymentPage.Create(room, id))) }
            Text(card.str("notes").ifBlank { "등록된 회의록이 없어요." })
            Action(if (manager) "회의록 · 시간 편집" else "회의록 편집") { editing = true }
        } else {
            var base by remember { mutableStateOf(card) }
            var at by remember { mutableStateOf(time) }
            var notes by remember { mutableStateOf(TextFieldValue(card.str("notes"))) }
            val stale = base.num("revision") != card.num("revision")
            if (manager) Input("한국 시간 YYYY-MM-DD HH:mm", at) { if (!busy) at = it }
            OutlinedTextField(notes, { if (it.text.length <= 8000) notes = it }, Modifier.fillMaxWidth(), enabled = !busy,
                label = { Text("회의록 · 문장을 선택해 할 일 배정") }, minLines = 4, maxLines = 12)
            if (stale) {
                Text("다른 참여자가 수정했어요. 최신본과 비교해 주세요.", color = MaterialTheme.colorScheme.error)
                Text("$time\n" + card.str("notes"))
                Action("내 입력으로 계속 편집") {
                    if (at == base.str("at").shortDate()) at = time
                    if (notes.text == base.str("notes")) notes = TextFieldValue(card.str("notes"))
                    base = card
                }
            }
            val changedTime = manager && at.trim() != base.str("at").shortDate()
            Strip {
                Action("저장", !busy && !stale && (!changedTime || at.isNotBlank())) {
                    change(path, data = buildJsonObject {
                        put("revision", base.num("revision"))
                        put("notes", notes.text)
                        if (changedTime) put("at", at.trim().replace(" ", "T"))
                    }) { editing = false }
                }
                Action("취소", !busy) { editing = false }
            }
            val selected = notes.text.substring(notes.selection.min, notes.selection.max).trim()
            var seed by remember { mutableStateOf("") }
            if (selected.length > 255) Text("할 일로 배정할 문장은 255자까지 선택해 주세요.")
            Action("선택한 문장으로 할 일 만들기", selected.length in 1..255 && !busy) { seed = selected }
            if (seed.isNotBlank()) key(seed) {
                TaskEditor(room, data, meetingId = id, seed = seed) { seed = "" }
            }
        }
        data.list("tasks").filter { it.num("meetingId") == id }.forEach { task ->
            TextButton({ navigate(FeatureRoute.Studio(StudioTab.ROOMS, room, "TASK/" + task.num("id"))) }) {
                Text("연결된 할 일 · " + task.str("body"))
            }
        }
        if (manager && card.flag("repeatable")) {
            var repeating by remember { mutableStateOf(false) }
            TextButton({ repeating = !repeating }) { Text(if (repeating) "반복 설정 접기" else "매주 반복") }
            if (!repeating) return@Tile
            var weeks by remember { mutableStateOf("1") }
            Input("매주 같은 시각에 추가할 횟수 (1~12)", weeks) { weeks = it.filter(Char::isDigit).take(2) }
            ConfirmAction("반복 추가", "매주 같은 시각에 모임을 ${weeks}회 추가할까요?",
                !busy && (weeks.toIntOrNull() ?: 0) in 1..12) { change("$path/repeat?weeks=$weeks", "POST") }
        }
    }
}
