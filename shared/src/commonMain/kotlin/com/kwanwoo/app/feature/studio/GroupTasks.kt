package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.serviceDay
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.feature.todo.TodoDatePicker
import kotlinx.serialization.json.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private val states = mapOf("OPEN" to "대기", "DOING" to "진행 중", "DONE" to "완료")

@Composable
internal fun Studio.Task(room: String, data: JsonObject, task: JsonObject, prefix: String = "") {
    Tile(prefix + task.str("body")) {
        val done = task.flag("done")
        val state = states[task.str("state")] ?: if (done) "완료" else "대기"
        val due = task.str("due")
        Text("$state · " + task.str("assignee") + " · " + due.ifBlank { "기한 없음" })
        if (!done && due.isNotBlank() && due < serviceDay()) Text("기한 지남", color = MaterialTheme.colorScheme.error)
        val path = "/tasks/" + task.num("id")
        val meeting = task.num("meetingId")
        var editing by remember { mutableStateOf(false) }
        if (editing && task.flag("editable")) TaskEditor(room, data, task) { editing = false }
        else Strip {
            if (task.flag("editable")) {
                Action(if (done) "다시 열기" else "완료", !busy) { change("$path?done=" + !done) }
                Action("수정") { editing = true }
            }
            if (meeting > 0) Action("모임 보기") { navigate(FeatureRoute.Studio(StudioTab.ROOMS, room, "MEETING/$meeting")) }
            if (task.flag("removable")) ConfirmButton("삭제", "이 그룹 할 일을 삭제할까요?", !busy) { change(path, "DELETE") }
        }
    }
}

internal data class TaskFields(val body: String, val assignee: Long, val due: String?, val state: String = "OPEN") {
    fun mergeUnchanged(base: TaskFields, latest: TaskFields) = TaskFields(
        body = if (body == base.body) latest.body else body,
        assignee = if (assignee == base.assignee) latest.assignee else assignee,
        due = if (due == base.due) latest.due else due,
        state = if (state == base.state) latest.state else state,
    )

    fun payload(revision: Long?, meetingId: Long?, key: String): JsonObject = buildJsonObject {
        put("body", body.trim())
        put("assignee", assignee)
        put("due", due)
        if (revision == null) {
            if (meetingId != null) put("meetingId", meetingId)
            put("key", key)
        } else {
            put("revision", revision)
            put("state", state)
        }
    }
}

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun Studio.TaskEditor(
    room: String, data: JsonObject, task: JsonObject? = null,
    meetingId: Long? = null, seed: String = "", close: (() -> Unit)? = null,
) {
    var revision by remember { mutableStateOf(task?.num("revision")) }
    val server = TaskFields(
        task?.str("body") ?: seed, task?.num("assigneeId") ?: 0,
        task?.str("due")?.ifBlank { null }, task?.str("state")?.takeIf { it in states } ?: "OPEN"
    )
    var base by remember { mutableStateOf(server) }
    var fields by remember { mutableStateOf(server) }
    val key = remember(fields, meetingId) { Uuid.random().toString() }
    var calendar by remember { mutableStateOf(false) }
    Input("할 일 (최대 255자)", fields.body) { fields = fields.copy(body = it.take(255)) }
    Action(fields.due ?: "마감일 선택", !busy) { calendar = true }
    if (calendar) TodoDatePicker(fields.due, busy, null, { calendar = false }) {
        fields = fields.copy(due = it)
        calendar = false
    }
    if (task == null || task.flag("removable")) {
        Text("담당자")
        MemberPicker(data.list("members"), fields.assignee) { fields = fields.copy(assignee = it) }
    }
    if (task != null) Strip {
        states.forEach { (value, label) ->
            FilterChip(fields.state == value, { fields = fields.copy(state = value) }, { Text(label) })
        }
    }
    val stale = revision != task?.num("revision")
    if (stale) {
        Text("다른 참여자가 수정했어요. 변경 사항을 확인한 후 계속하세요.", color = MaterialTheme.colorScheme.error)
        Action("수정한 항목을 유지하고 최신본과 병합") {
            fields = fields.mergeUnchanged(base, server)
            base = server
            revision = task?.num("revision")
        }
    }
    Strip {
        Action(if (task == null) "배정" else "저장", !busy && !stale && fields.assignee > 0 && fields.body.isNotBlank()) {
            val path = if (task == null) "/rooms/${room.encoded()}/tasks" else "/tasks/" + task.num("id")
            val submitted = fields
            change(path, if (task == null) "POST" else "PATCH", fields.payload(revision, meetingId, key)) {
                if (fields == submitted) {
                    if (close != null) close() else fields = fields.copy(body = "", due = null)
                }
            }
        }
        if (close != null) Action("취소", !busy, close)
    }
}
