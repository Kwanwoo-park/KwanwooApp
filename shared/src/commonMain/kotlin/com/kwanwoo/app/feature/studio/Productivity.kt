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
        Action("이전 달") { offset-- }
        Action("이번 달") { offset = 0; selected = "" }
        Action("다음 달") { offset++ }
    }
    Load("/month?offset=$offset") { result ->
        val m = result.jsonObject
        Tile(m.str("month")) {
            Text("할 일 완료 ${m.num("completed")}건 · 일기 ${m.num("diaries")}편 · 글 ${m.num("posts")}개")
            Text("집중 ${m.num("minutes")}분")
        }
        val days = m.list("entries").groupBy { it.str("day") }
        Strip {
            Action("전체") { selected = "" }
            days.keys.forEach { date -> Action(date.takeLast(2) + "일") { selected = date } }
        }
        days.filter { selected.isEmpty() || it.key == selected }.forEach { (day, entries) ->
            Tile(day) {
                entries.forEach {
                    val text = it.str("kind") + " · " + it.str("title")
                    val id = it.str("link").substringAfter("/board/view?id=", "").toLongOrNull()
                    if (id == null) Text(text) else TextButton({ post(id) }) { Text(text) }
                }
            }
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
                Action("집중 시작", (minutes.toIntOrNull() ?: 0) in 5..90) { change("/focus?minutes=$minutes", "POST") }
            }
            Text("오늘 ${f.num("today")}분 · 최근 7일 ${f.num("week")}분")
        }
    }
}

@Composable internal fun Studio.Notes() {
    var folder by remember { mutableStateOf("") }
    var open by remember { mutableStateOf("") }
    Load("/notes") { result ->
        val notes = result.jsonArray.map { it.jsonObject }
        Strip {
            Action("전체") { folder = "" }
            notes.map { it.str("folder") }.distinct().filter { it.isNotBlank() }.forEach { f -> Action(f) { folder = f } }
        }
        notes.filter { folder.isEmpty() || it.str("folder") == folder }.forEach { n ->
            val id = n.str("id")
            key(id) {
                Tile(n.str("title")) {
                    Text(n.str("owner") + " · " + n.str("folder").ifBlank { "미분류" } + if (n.str("role") == "READ") " · 읽기 전용" else "")
                    Action(if (open == id) "접기" else "열기") { open = if (open == id) "" else id }
                    if (open == id) Note(n)
                }
            }
        }
    }
}

@Composable private fun Studio.Note(n: JsonObject) {
    val path = "/notes/" + n.str("id")
    var dir by remember { mutableStateOf(n.str("folder")) }
    Load(path) { data ->
        val note = data.jsonObject
        var title by remember(note) { mutableStateOf(note.str("title")) }
        var text by remember(note) { mutableStateOf(note.str("content")) }
        if (n.str("role") == "READ") Text(text)
        else {
            Input("제목", title) { title = it }
            Input("내용", text, true) { text = it }
            Action("내용 저장") {
                change(path, data = buildJsonObject { put("title", title); put("content", text); put("version", note.num("version")) })
            }
        }
    }
    Input("폴더 이름", dir) { dir = it }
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
