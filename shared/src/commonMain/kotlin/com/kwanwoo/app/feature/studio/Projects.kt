package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.serviceDay
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.feature.memo.loadMemo
import com.kwanwoo.app.feature.organizer.ORGANIZER
import com.kwanwoo.app.feature.organizer.SavedPost
import com.kwanwoo.app.feature.todo.TodoDatePicker
import io.ktor.client.call.body
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private val lanes = linkedMapOf("OPEN" to "예정", "DOING" to "진행 중", "DONE" to "완료")

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun Studio.CreateProject(route: FeatureRoute.Studio, label: String, enabled: Boolean, fields: JsonObject) {
    val key = remember(fields) { Uuid.random().toString() }
    Action(label, enabled && !busy) {
        perform {
            val data = buildJsonObject {
                put("key", key)
                fields.forEach { (name, value) -> put(name, value) }
            }
            val id = studio("/projects", "POST", data).jsonPrimitive.long
            route.project = id
            route.templateKey = ""
            route.tab = StudioTab.PROJECTS
            "프로젝트를 만들었어요."
        }
    }
}

@Composable
internal fun Studio.Projects(route: FeatureRoute.Studio) {
    val id = route.project
    if (id != null) {
        Action("← 프로젝트 목록") { leave { route.project = null } }
        val path = "/projects/$id"
        Load(path) { response ->
            key(id) { ProjectDetail(route, path, response.jsonObject) }
        }
        return
    }
    var adding by remember { mutableStateOf(false) }
    Strip {
        Action(if (adding) "닫기" else "새 프로젝트") { adding = !adding }
        Action("템플릿으로 시작") { route.tab = StudioTab.TEMPLATES }
    }
    if (adding) Tile("새 프로젝트") {
        var title by remember { mutableStateOf("") }
        var room by remember { mutableStateOf("") }
        Input("이름", title) { title = it.take(120) }
        Text("채팅방을 선택하면 현재 참여자와 앞으로 들어오는 참여자가 함께 볼 수 있어요.")
        Load("/rooms", allowEmpty = true) { result ->
            Strip {
                FilterChip(room.isEmpty(), { room = "" }, label = { Text("나만 보기") })
                result.jsonArray.forEach { row ->
                    val obj = row.jsonObject
                    FilterChip(room == obj.str("id"), { room = obj.str("id") }, label = { Text(obj.str("name")) })
                }
            }
        }
        CreateProject(route, "만들기", title.isNotBlank(), buildJsonObject {
            put("title", title)
            if (room.isNotBlank()) put("room", room)
        })
    }
    var archived by remember { mutableStateOf(false) }
    Strip {
        FilterChip(!archived,{archived=false},label={Text("진행 중")})
        FilterChip(archived,{archived=true},label={Text("보관한 프로젝트")})
    }
    Load("/projects") { list ->
        val visible=list.jsonArray.filter { it.jsonObject.flag("archived")==archived }
        if(visible.isEmpty()) Text("프로젝트가 없어요.")
        visible.forEach { value ->
            val p = value.jsonObject
            Tile(p.str("title")) {
                Text(if (p.str("room").isBlank()) "개인" else "채팅방 공동 작업")
                Action("프로젝트 열기") { route.project = p.num("id") }
            }
        }
    }
}

@Composable
private fun Studio.ProjectDetail(route: FeatureRoute.Studio, path: String, p: JsonObject) {
    val room = p.str("room")
    val cards = p.list("cards")
    val done = cards.count { it.str("state") == "DONE" }
    var editing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    Tile(p.str("title")) {
        if (room.isNotEmpty()) {
            Text("함께하는 사람 · " + p.list("people").joinToString { it.str("name") })
            Action("채팅방 열기") { leave { source("/chat/chatRoom?roomId=" + room.encoded()) } }
        } else Text("개인 프로젝트")
        if (editing) {
            if (room.isNotEmpty() && !p.flag("archived")) EditingPresence(path)
            DocumentEditor(p, path, p.flag("manage")) { editing = false }
        } else {
            BlockView(p.str("body"), source)
            Action("메모 수정") { editing = true }
        }
        Text("$done / ${cards.size} 완료")
        LinearProgressIndicator(progress = { done.toFloat() / cards.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
    }
    if (editing) return
    var export by remember { mutableStateOf(false) }
    if(export) {
        Load("$path/template") { doc ->
            Tile("개인 템플릿 · 이름과 내용을 확인해 주세요.") {
                DocumentEditor(doc.jsonObject,"/templates",true) { export=false }
            }
        }
        return
    }
    var history by remember { mutableStateOf(false) }
    Strip {
        if (p.flag("manage")) {
            Action(if(p.flag("archived")) "보관 해제" else "보관하기",!busy) {
                change("$path/archive",data=buildJsonObject { put("archived",!p.flag("archived")) })
            }
            Action("템플릿으로 저장") { export=true }
        }
        Action("변경 이력") { history=!history }
    }
    if(history) Load("$path/history") { rows ->
        rows.jsonArray.forEach { raw ->
            val item=raw.jsonObject
            Text(item.str("time").shortDate()+" · "+item.str("actor")+" · "+item.str("text"))
        }
    }
    Strip {
        Action(if (adding) "닫기" else "할 일 추가") { adding = !adding; picking = false }
        Action(if (picking) "선택 닫기" else "기존 할 일 연결") { picking = !picking; adding = false }
    }
    if (picking) Tile("연결할 할 일 선택") {
        var page by remember { mutableIntStateOf(0) }
        Load("$path/available?page=$page", allowEmpty = true) { result ->
            val list = result.jsonArray
            if (list.isEmpty()) Text("연결할 할 일이 없어요.")
            list.forEach { row ->
                val task = row.jsonObject
                Action(listOf(task.str("body"), task.str("due")).filter { it.isNotBlank() }.joinToString(" · "), !busy) {
                    change("$path/links", "POST", buildJsonObject {
                        put("kind", "TASK")
                        put("sourceId", task.num("id"))
                    }) { picking = false }
                }
            }
            PageControls(page, list.size == 30) { page = it }
        }
    }
    if (adding) Tile("예정에 추가") { NewCard(p, path) { adding = false } }
    Text("칸반 보드", style = MaterialTheme.typography.titleMedium)
    var person by remember { mutableLongStateOf(0) }
    var date by remember { mutableStateOf("전체") }
    if(room.isNotBlank()) Strip {
        FilterChip(person==0L,{person=0},label={Text("모든 담당자")})
        p.list("people").forEach { member ->
            FilterChip(person==member.num("id"),{person=member.num("id")},label={Text(member.str("name"))})
        }
    }
    Strip { listOf("전체","오늘 마감","기한 지남","마감일 없음").forEach { kind ->
        FilterChip(date==kind,{date=kind},label={Text(kind)})
    } }
    val today=serviceDay()
    val visible=cards.filter { c ->
        val due=c.str("due")
        (person==0L || person==c.num("assigneeId")) && when(date) {
            "오늘 마감" -> due==today
            "기한 지남" -> due.isNotBlank() && due<today && c.str("state")!="DONE"
            "마감일 없음" -> due.isBlank()
            else -> true
        }
    }
    Strip {
        lanes.forEach { (state, title) ->
            val group = visible.filter { it.str("state") == state }
            Column(Modifier.width(270.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$title · ${group.size}", style = MaterialTheme.typography.titleMedium)
                group.forEachIndexed { index,card -> key(card.num("id")) {
                    Tile(card.str("body")) {
                        Text(card.str("assignee") + " · " + card.str("due").ifBlank { "마감일 없음" })
                        val cardPath = "$path/cards/"+card.num("id")
                        var describing by remember { mutableStateOf(false) }
                        fun saveDescription(text: String, revision: Long) {
                            change("$cardPath/description",data=buildJsonObject {
                                put("description",text)
                                put("itemRevision",revision)
                            }) { describing=false }
                        }
                        val editable = card.flag("editable")
                        val version = card.num("itemRevision")
                        if (!describing && card.str("description").isNotBlank()) {
                            BlockView(card.str("description"), source,
                                onCheck = if (editable && !busy) { next -> saveDescription(next,version) } else null)
                        }
                        if (editable) Action(if (describing) "설명 닫기" else "설명 수정", !busy) { describing=!describing }
                        if (describing && editable) {
                            var description by remember { mutableStateOf(card.str("description")) }
                            val base = remember { version }
                            BlockInput("설명 · 4,000자",description, enabled = !busy) { description=it }
                            if (base != version) Text("다른 사람이 설명을 바꿨어요. 내 입력을 복사하고 다시 열어 주세요.")
                            Action("설명 저장",!busy && base == version && description.length<=4000) {
                                saveDescription(description,base)
                            }
                        }
                        if(p.flag("manage")) Row {
                            fun swap(i: Int) = change("$cardPath/position",data=buildJsonObject { put("adjacent",group[i].num("id")) })
                            if(index>0) Action("위",!busy) { swap(index-1) }
                            if(index<group.lastIndex) Action("아래",!busy) { swap(index+1) }
                        }
                        if (card.flag("editable")) Row {
                            lanes.filterKeys { it != state }.forEach { (next, name) ->
                                TextButton(onClick = {
                                    change("$path/cards/"+card.num("id"), data = moveCard(card, next))
                                }, enabled = !busy) { Text("$name 이동") }
                            }
                        }
                        Row {
                            TextButton(onClick = { openTask(room, card) }) { Text("할 일 열기") }
                            Unlink(path, card)
                        }
                    }
                } }
            }
        }
    }
    Tile("마감 일정") {
        val schedule = cards.filter { it.str("due").isNotBlank() }.sortedBy { it.str("due") }
        if (schedule.isEmpty()) Text("마감일을 지정하면 여기에 표시돼요.")
        schedule.forEach { card -> Action(card.str("due")+" · "+card.str("body")) { openTask(room, card) } }
    }
    Tile("연결한 자료") {
        p.list("links").forEach { item -> key(item.num("id")) {
            val board = item.str("kind") == "BOARD"
            val id = item.num("sourceId")
            Text(if (board) "게시글" else "내 메모")
            Action(item.str("title").ifBlank { "자료 열기" }, !busy) {
                if (board) source("/board/view?id=$id")
                else perform {
                    navigate(FeatureRoute.SavedMemo(loadMemo(id)))
                    ""
                }
            }
            Unlink(path, item)
        } }
        Action(if (linking) "닫기" else "자료 연결") { linking = !linking }
        if (linking) Attach(path, room.isEmpty()) { linking = false }
    }
    if (p.flag("manage")) ConfirmButton("프로젝트 삭제", "메모와 연결을 삭제할까요? 원본 자료와 할 일은 유지돼요.", !busy) {
        change(path, "DELETE") { route.project = null }
    }
}

internal fun moveCard(card: JsonObject, state: String) = buildJsonObject {
    put("from", card.str("state"))
    put("state", state)
    put("revision", card.num("revision"))
}

private fun Studio.openTask(room: String, card: JsonObject) {
    val id = card.num("taskId")
    if (room.isEmpty()) source("/todo?task=$id")
    else navigate(FeatureRoute.Studio(StudioTab.ROOMS, room, "TASK/$id"))
}

@Composable
private fun Studio.Unlink(path: String, item: JsonObject) {
    if (item.flag("removable")) ConfirmButton("해제", "원본을 유지하고 연결만 해제할까요?", !busy) {
        change("$path/items/"+item.num("id"), "DELETE")
    }
}

@Composable
internal fun DateChoice(label: String, date: String?, busy: Boolean, onChange: (String?) -> Unit) {
    var calendar by remember { mutableStateOf(false) }
    Action("$label · " + (date ?: "선택"), !busy) { calendar = true }
    if (calendar) TodoDatePicker(date, busy, null, { calendar = false }, clearLabel = "날짜 지우기") {
        onChange(it)
        calendar = false
    }
}

@Composable
private fun Studio.NewCard(p: JsonObject, path: String, close: () -> Unit) {
    var content by remember { mutableStateOf("") }
    var due by remember { mutableStateOf<String?>(null) }
    var person by remember { mutableLongStateOf(0L) }
    Input("할 일", content) { content = it.take(255) }
    DateChoice("마감일", due, busy) { due = it }
    if (p.str("room").isNotEmpty()) Strip {
        FilterChip(person == 0L, { person = 0L }, label = { Text("나에게 배정") })
        p.list("people").forEach { member ->
            FilterChip(person == member.num("id"), { person = member.num("id") }, label = { Text(member.str("name")) })
        }
    }
    Action("추가", !busy && content.isNotBlank()) {
        change("$path/cards", "POST", buildJsonObject {
            put("body", content)
            put("due", due)
            if (person > 0) put("assignee", person)
        }, close)
    }
}

@OptIn(ExperimentalUuidApi::class)
@Composable
private fun Studio.EditingPresence(path: String) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    var editors by remember(path) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(path, foreground) {
        editors = emptyList()
        if (!foreground) return@LaunchedEffect
        // A new session per foreground interval keeps a late leave from removing a new editor.
        val tab = Uuid.random().toString()
        suspend fun update(editing: Boolean) = api.studio("$path/editors", "PUT", buildJsonObject {
            put("tab", tab)
            put("editing", editing)
        })
        try {
            while (true) {
                editors = try {
                    update(true).jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    emptyList()
                }
                delay(12_000)
            }
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(2_000) { runCatching { update(false) } }
            }
        }
    }
    if (editors.isNotEmpty()) Text("함께 편집 중 · " + editors.joinToString(), style = MaterialTheme.typography.labelLarge)
}

internal fun projectBoardId(input: String): Long? {
    val text = input.trim()
    val id = if (text.all { it in '0'..'9' }) text else {
        val url = secureStudyUrl(text) ?: return null
        if (url.encodedPath != "/board/view") return null
        url.parameters.getAll("id")?.singleOrNull() ?: return null
    }
    return id.toLongOrNull()?.takeIf { it > 0 && it.toString() == id }
}

@Composable
private fun Studio.Attach(path: String, personal: Boolean, close: () -> Unit) {
    fun attach(kind: String, id: Long) = change("$path/links", "POST", buildJsonObject {
        put("kind", kind)
        put("sourceId", id)
    }, close)
    var number by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf<List<SavedPost>>(emptyList()) }
    Input("게시글 번호 또는 주소", number) { number = it.take(2048) }
    val boardId = remember(number) { projectBoardId(number) }
    if (number.isNotBlank() && boardId == null) Text("이 서버의 게시글 주소나 번호를 확인해 주세요.", color = MaterialTheme.colorScheme.error)
    Action("게시글 연결", !busy && boardId != null) { boardId?.let { attach("BOARD", it) } }
    Action("저장한 글에서 선택", !busy) {
        perform {
            saved = authorizedGet("$ORGANIZER/bookmarks").body<List<SavedPost>>()
            if (saved.isEmpty()) "저장한 게시글이 없어요." else ""
        }
    }
    saved.forEach { post -> Action(post.text?.take(60) ?: post.author, !busy) { attach("BOARD", post.id) } }
    if (personal) Load("/notes", allowEmpty = true) { values ->
        values.jsonArray.map { it.jsonObject }.filter { it.str("role") == "OWNER" }.forEach { note ->
            Action("내 메모 · "+note.str("title"), !busy) { attach("MEMO", note.num("id")) }
        }
    }
}
