package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.absoluteServerUrl
import kotlinx.serialization.json.*

@Composable internal fun Studio.Posts() {
    Text("글 작성 화면에서 사진을 선택하고 서버에 임시저장할 수 있어요. 삭제한 글은 30일 동안 복구할 수 있어요.")
    Load("/posts") { list ->
        list.jsonArray.forEach { item ->
            val p = item.jsonObject
            key(p.str("id")) { Post(p) }
        }
    }
}

@Composable private fun Studio.Post(p: JsonObject) {
    val path = "/posts/" + p.str("id")
    val trash = p.str("status") == "TRASH"
    val time = p.str("at").shortDate()
    val state = when (p.str("status")) {
        "SCHEDULED" -> "예약 · $time"
        "TRASH" -> "휴지통 · $time 만료"
        else -> "임시저장"
    }
    var content by remember(p) { mutableStateOf(p.str("content")) }
    var at by remember(p) { mutableStateOf(time) }
    var public by remember(p) { mutableStateOf(p.str("visibility") == "PUBLIC") }
    var confirm by remember { mutableStateOf(false) }
    fun save(live: Boolean, scheduled: Boolean = false) {
        val data = buildJsonObject {
            put("content", content)
            put("visibility", if (public) "PUBLIC" else "PRIVATE")
            put("publish", live)
            if (scheduled) put("at", at.trim().replace(" ", "T"))
        }
        change(path, data = data)
    }
    Tile(state) {
        Strip {
            p["photos"]?.jsonArray?.forEach { AsyncImage(it.jsonPrimitive.content.absoluteServerUrl(), "게시글 사진", Modifier.size(90.dp)) }
        }
        if (trash) {
            Text(content)
            Action("복원") { change("$path/restore", "POST") }
        } else {
            Input("본문", content, true) { content = it }
            Text(if (public) "공개" else "비공개")
            Switch(public, { public = it })
            Input("예약 시각 · 한국 시간 YYYY-MM-DD HH:mm", at) { at = it }
            Strip {
                Action("저장") { save(false) }
                Action("예약", at.isNotBlank()) { save(false, true) }
                Action("지금 발행") { save(true) }
            }
        }
        Action("영구 삭제") { confirm = true }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("글과 사진을 영구 삭제할까요?") },
            confirmButton = { TextButton({ confirm = false; change(path,"DELETE") }) { Text("삭제") } },
            dismissButton = { TextButton({ confirm = false }) { Text("취소") } })
    }
}

@Composable internal fun Studio.Muted() {
    Load("/muted") { list ->
        list.jsonArray.forEach {
            val member = it.jsonObject
            Action(member.str("name") + " · 피드에 다시 표시") { change("/mute/${member.str("id")}?mute=false") }
        }
    }
}

@Composable internal fun Studio.Reactions(route: FeatureRoute.Studio) {
    val path = "/reactions/" + route.target
    Load(path) {
        val reactions = it.jsonObject
        val counts = reactions.getValue("counts").jsonObject
        Tile("반응 · 같은 이모지를 다시 누르면 취소돼요") {
            for (icons in listOf("👍","❤️","😂","😮","😢","👏").chunked(3)) Strip {
                icons.forEach { icon ->
                    val mine = reactions.str("mine") == icon
                    FilterChip(mine, { change("$path?emoji=" + if (mine) "" else icon.encoded()) },
                        { Text("$icon ${counts.num(icon)}") })
                }
            }
        }
        if (route.target.startsWith("chat/")) {
            Action("채팅방에 고정") { change("/pins/" + route.target.substringAfter("/") + "?pinned=true") }
        }
        if (route.author > 0) Action("팔로우 유지하고 작성자 숨기기") { change("/mute/${route.author}?mute=true") }
    }
}

@Composable internal fun Studio.Rooms(initial: String, target: String) {
    var room by remember { mutableStateOf(initial) }
    Load("/rooms") { rooms ->
        Strip {
            rooms.jsonArray.forEach {
                val r = it.jsonObject
                FilterChip(room == r.str("id"), { room = r.str("id") }, { Text(r.str("name")) })
            }
        }
        if (room.isNotBlank() && rooms.jsonArray.none { it.jsonObject.str("id") == room }) {
            Text("더 이상 참여 중인 방이 아닙니다. 다른 방을 선택해 주세요.")
        } else if (room.isNotBlank()) key(room) {
            val path = "/rooms/" + room.encoded()
            Load(path) { result ->
                val data = result.jsonObject
                val selected = target.takeIf { room == initial }.orEmpty()
                val tasks = data.list("tasks")
                val selectedTask = tasks.firstOrNull { selected == "TASK/" + it.str("id") }
                if (selected.startsWith("TASK/")) {
                    if (selectedTask == null) Text("해당 할 일이 없습니다.")
                    else Task(selectedTask, "배정된 할 일 · ")
                }
                val meeting = selected.substringAfter("MEETING/", "").toLongOrNull()
                if (meeting != null) Load("$path/meetings/$meeting") { Meeting(path, it.jsonObject) }
                Tile("방장 공지") {
                    var notice by remember(data.str("announcement")) { mutableStateOf(data.str("announcement")) }
                    if (data.flag("host")) {
                        Input("내용을 지우면 해제", notice) { notice = it }
                        Action("공지 저장") { change("$path/notice", data = buildJsonObject { put("body", notice) }) }
                    } else Text(notice.ifEmpty { "아직 공지가 없어요." })
                }
                data.list("pins").forEach { p ->
                    Tile("고정한 메시지") {
                        Text(p.str("text"))
                        Action("고정 해제") { change("/pins/${p.str("id")}?pinned=false") }
                    }
                }
                Tile("그룹 할 일") {
                    var person by remember { mutableLongStateOf(0) }
                    var task by remember { mutableStateOf("") }
                    var due by remember { mutableStateOf("") }
                    Input("할 일", task) { task = it }
                    Input("마감일 YYYY-MM-DD (선택)", due) { due = it }
                    Strip {
                        for (m in data.list("members")) FilterChip(person == m.num("id"), { person = m.num("id") }, { Text(m.str("name")) })
                    }
                    Action("배정", person > 0 && task.isNotBlank()) {
                        change("$path/tasks", "POST", buildJsonObject {
                            put("body", task); put("assignee", person)
                            if (due.isNotBlank()) put("due", due)
                        }) { task = "" }
                    }
                }
                tasks.filter { it != selectedTask }.forEach { Task(it, "") }
                Load("$path/meetings") { response ->
                    response.jsonArray.map { it.jsonObject }.filter { it.num("id") != meeting }
                        .forEach { Meeting(path, it) }
                }
            }
        }
    }
}

@Composable private fun Studio.Task(t: JsonObject, prefix: String) {
    Tile(prefix + t.str("body")) {
        val done = t.flag("done")
        Text((if (done) "✓ " else "") + t.str("assignee") + " · " + t.str("due").ifBlank { "기한 없음" })
        val task = "/tasks/" + t.num("id")
        Strip {
            if (t.flag("editable")) Action(if (done) "다시 열기" else "완료") { change("$task?done=" + !done) }
            if (t.flag("removable")) Action("삭제") { change(task,"DELETE") }
        }
    }
}

@Composable private fun Studio.Meeting(path: String, m: JsonObject) {
    Tile(m.str("title")) {
        Text(m.str("at").shortDate() + " · 한국 시간")
        val labels = mapOf("YES" to "참석", "NO" to "불참", "MAYBE" to "미정")
        Text(m.list("replies").joinToString(" · ") { it.str("name") + " " + labels[it.str("answer")] })
        Strip {
            labels.forEach { (answer, label) ->
                Action(label) { change(path + "/meetings/" + m.num("id") + "/attendance?answer=" + answer) }
            }
        }
        Text(m.str("notes").ifBlank { "등록된 회의록이 없어요." })
    }
}
