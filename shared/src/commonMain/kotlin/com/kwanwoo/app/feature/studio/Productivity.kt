package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlin.time.Clock

@Composable internal fun Studio.Month() {
    var offset by remember { mutableIntStateOf(0) }
    var selected by remember(offset) { mutableStateOf("") }
    Strip {
        Action("이전 달", offset > -1199) { offset-- }
        Action("이번 달") { offset = 0; selected = "" }
        Action("다음 달", offset < 1199) { offset++ }
    }
    Load("/month?offset=$offset") { result ->
        val m = result.jsonObject
        Tile(m.str("month")) {
            Text("할 일 완료 ${m.num("completed")}건 · 일기 ${m.num("diaries")}편 · 글 ${m.num("posts")}개")
            Text("집중 ${m.num("minutes")}분")
        }
        val days = m.list("entries").groupBy { it.str("day") }
        MonthGrid(m.str("month"), days.mapValues { it.value.size }, selected) { selected = it }
        if (selected.isNotEmpty()) {
            Action("한 달 전체 보기") { selected = "" }
            Tile(selected) { Agenda(days[selected].orEmpty()) }
        } else {
            if (days.isEmpty()) Text("등록된 일정이 없어요.")
            days.forEach { (day, entries) -> Tile(day) { Agenda(entries) } }
        }
    }
}

@Composable internal fun Studio.Focus() {
    var minutes by remember { mutableStateOf("25") }
    Load("/focus") {
        val f = it.jsonObject
        val remaining = f.num("remaining")
        var seconds by remember(f) { mutableLongStateOf((remaining + 999) / 1000) }
        LaunchedEffect(f) {
            if (remaining > 0) {
                val end = Clock.System.now().toEpochMilliseconds() + remaining
                while (seconds > 0) {
                    delay(500)
                    seconds = ((end - Clock.System.now().toEpochMilliseconds() + 999) / 1000).coerceAtLeast(0)
                }
                refresh()
                message = "집중을 마쳤어요."
            }
        }
        Tile("집중 타이머") {
            if (remaining > 0) {
                Text("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", style = MaterialTheme.typography.displayMedium)
                Action("기록 없이 중단") { change("/focus", "DELETE") }
            } else {
                Input("집중 시간 (5~90분)", minutes) { minutes = it.filter(Char::isDigit).take(2) }
                FocusStart(minutes.toIntOrNull())
            }
            Text("오늘 ${f.num("today")}분 · 최근 7일 ${f.num("week")}분")
        }
    }
}

@Composable internal fun Studio.Notes() {
    var folder by remember { mutableStateOf("") }
    var open by remember { mutableStateOf("") }
    var videoNotes by remember { mutableStateOf<Map<Long, JsonObject>>(emptyMap()) }
    Load("/video-notes", allowEmpty = true) { links ->
        LaunchedEffect(links) {
            videoNotes = links.jsonArray.map { it.jsonObject }.associateBy { it.num("memo") }
        }
    }
    Load("/notes") { result ->
        val notes = result.jsonArray.map { it.jsonObject }
        val folders = notes.map { it.str("folder") }.distinct().filter { it.isNotBlank() }
        LaunchedEffect(folders) {
            if (folder !in folders) folder = ""
        }
        val selected = notes.firstOrNull { it.str("id") == open }
        if (selected != null) {
            key(open) {
                Action("메모 목록") { leave { open = "" } }
                Tile(selected.str("title")) { Note(selected) }
            }
            return@Load
        }
        Strip {
            Action("전체") { folder = "" }
            folders.forEach { f -> Action(f) { folder = f } }
        }
        notes.filter { folder.isEmpty() || it.str("folder") == folder }.forEach { n ->
            val id = n.str("id")
            key(id) {
                Tile(n.str("title")) {
                    Text(n.str("owner") + " · " + n.str("folder").ifBlank { "미분류" } + if (n.str("role") == "READ") " · 읽기 전용" else "")
                    Strip {
                        Action("열기") { open = id }
                        videoNotes[n.num("id")]?.let { link ->
                            val seconds = link.num("at").toInt()
                            if (link.flag("available")) Action("영상 ${seconds / 60}분 ${seconds % 60}초") {
                                film(link.num("video"), seconds)
                            } else Text("추천이 해제된 영상입니다.")
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Studio.Note(n: JsonObject) {
    val path = "/notes/" + n.str("id")
    var dir by remember(n.str("folder")) { mutableStateOf(n.str("folder")) }
    Load(path) { data ->
        when (n.str("role")) {
            "OWNER", "EDIT" -> SharedEditor(path, data.jsonObject, n.str("role") == "OWNER")
            else -> Text(data.jsonObject.str("content"))
        }
    }
    Input("폴더 이름", dir) { dir = it.take(50) }
    Action("폴더 이동") { change("$path/folder", data = buildJsonObject { put("name", dir) }) }
    if (n.str("role") == "OWNER") {
        var email by remember { mutableStateOf("") }
        fun share(target: String, role: String) {
            change("$path/share", "POST", buildJsonObject { put("email", target); put("role", role) })
        }
        Input("공유할 회원 이메일", email) { email = it }
        Strip {
            Action("읽기 공유", email.isNotBlank()) { share(email, "READ") }
            Action("편집 허용", email.isNotBlank()) { share(email, "EDIT") }
        }
        n.list("grants").forEach { grant ->
            val who = grant.str("email")
            Text(who + if (grant.str("role") == "EDIT") " · 편집" else " · 읽기")
            Action("공유 해제") { share(who, "REMOVE") }
        }
    }
}
