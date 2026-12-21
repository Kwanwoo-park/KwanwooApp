package com.kwanwoo.app.feature.organizer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import com.kwanwoo.app.feature.studio.serviceDay
import com.kwanwoo.app.feature.studio.shortDate
import com.kwanwoo.app.feature.chat.RoomPreference
import com.kwanwoo.app.feature.todo.TodoDatePicker
import io.ktor.client.call.body
import kotlinx.serialization.json.put

private val labels = mapOf("NORMAL" to "일반", "PINNED" to "상단 고정", "ARCHIVED" to "보관")

@Composable
internal fun RemotePanel.Rooms(
    summary: OrganizerSummary, room: String?, select: (String?) -> Unit, open: (String) -> Unit, changed: () -> Unit,
    showPolls: Boolean,
) {
    Load("rooms", { authorizedGet("$ORGANIZER/rooms").body<List<RoomPreference>>() }) { rooms ->
        if (room == null) {
            if (rooms.isEmpty()) Text("참여 중인 채팅방이 없습니다.")
            rooms.forEach { row ->
                Tile(row.name.ifBlank { "채팅방" }) {
                    Text(labels[row.placement].orEmpty() + if (row.bypassQuiet) " · 방해 금지 예외" else "")
                    Strip {
                        Action("관리") { select(row.roomId) }
                        Action("채팅방 열기") { open("/chat/chatRoom?roomId=${row.roomId}") }
                    }
                }
            }
        } else {
            Action("모든 채팅방", !busy) { select(null) }
            val current = rooms.firstOrNull { it.roomId == room }
            if (current == null) Text("참여 중인 채팅방을 찾을 수 없습니다.")
            else key(room) { Plan(current, summary.today, changed, showPolls) }
        }
        val pending = summary.pending.filter { room == null || it.roomId == room }
        if (pending.isNotEmpty()) Text("예약 내역", style = MaterialTheme.typography.titleMedium)
        pending.forEach { item ->
            Tile((if (item.failed) "발송 실패 · " else "") + item.at.shortDate()) {
                if (room == null) Text(rooms.firstOrNull { it.roomId == item.roomId }?.name.orEmpty())
                Text(item.body)
                Action(if (item.failed) "내역 삭제" else "예약 취소", !busy) {
                    submit("예약 내역을 정리했습니다.") {
                        require(com.kwanwoo.app.core.navigation.roomIdPattern.matches(item.id))
                        organize("/cancel/${item.id}")
                    }
                }
            }
        }
    }
}

@Composable
private fun RemotePanel.Plan(room: RoomPreference, today: String, changed: () -> Unit, showPolls: Boolean) {
    val path = roomPath(room.roomId)
    Tile(room.name.ifBlank { "채팅방" }) {
        Strip {
            labels.forEach { (value, label) ->
                FilterChip(room.placement == value, {
                    submit("채팅방 표시를 변경했습니다.", changed) {
                        organize("$path/settings") { put("placement", value) }
                    }
                }, label = { Text(label) }, enabled = !busy && room.placement != value)
            }
        }
        Action(if (room.bypassQuiet) "방해 금지 예외 해제" else "방해 금지 예외로 설정", !busy) {
            submit("예외 설정을 변경했습니다.", changed) {
                organize("$path/settings") { put("bypassQuiet", !room.bypassQuiet) }
            }
        }
        Text("채팅방 자체가 음소거된 경우 알림이 오지 않습니다.", style = MaterialTheme.typography.bodySmall)
        Action("옥상 초대 보내기", !busy) { submit("초대를 보냈습니다.") { organize("$path/invite") } }
    }
    Tile("예약 메시지") {
        var text by remember { mutableStateOf("") }
        FeatureField(text, { text = it }, "메시지 · 255자 이내", 255, enabled = !busy, multiline = true)
        PlanTime(today) { at ->
            Action("예약 발송", !busy && at != null && text.isNotBlank()) {
                submit("예약했습니다.", { text = "" }) {
                    organize("$path/schedule") { put("at", at); put("body", text.trim()) }
                }
            }
        }
    }
    Load(path, { authorizedGet(ORGANIZER + path).body<RoomPlan>() }) { plan ->
        Tile("채팅방 공지") {
            var expanded by remember { mutableStateOf(false) }
            Text(room.notice ?: "등록된 공지가 없습니다.")
            if (room.notice != null) Action("공지 해제", !busy) {
                submit("공지를 해제했습니다.", changed) { organize("$path/notice") { put("id", "") } }
            }
            Action("공지로 지정할 메시지 선택", !busy && plan.messages.isNotEmpty()) { expanded = !expanded }
            if (expanded) plan.messages.forEach { msg ->
                TextButton({
                    submit("공지를 저장했습니다.", { expanded = false; changed() }) {
                        organize("$path/notice") { put("id", msg.id) }
                    }
                }, enabled = !busy) { Text(msg.text) }
            }
        }
        if (showPolls) ConfirmPolls(path, today, plan) {}
    }
}

@Composable
internal fun RemotePanel.MeetingPolls(room: String, onConfirmed: () -> Unit) {
    val path = roomPath(room)
    Status()
    Load(path, { authorizedGet(ORGANIZER + path).body<RoomPlan>() }) { plan ->
        ConfirmPolls(path, serviceDay(), plan, onConfirmed)
    }
}

@Composable
private fun RemotePanel.ConfirmPolls(path: String, today: String, plan: RoomPlan, onConfirmed: () -> Unit) {
    val polls = plan.polls.filter { it.id in plan.canConfirm && it.winners().isNotEmpty() }
    if (polls.isEmpty()) return
    var expanded by remember(path) { mutableStateOf(false) }
    TextButton({ expanded = !expanded }, enabled = !busy) {
        Text("약속을 확정할 투표 ${polls.size}건 " + if (expanded) "▴" else "▾")
    }
    if (expanded) {
        for (poll in polls) {
            key(poll.id) {
                Tile("약속 확정 · ${poll.title}") {
                    Text("최다 득표 항목을 확정하면 참여자 모두에게 알림을 보냅니다.")
                    PlanTime(today) { at ->
                        for (index in poll.winners()) {
                            var confirm by remember { mutableStateOf(false) }
                            val label = "${poll.options[index]} · ${poll.counts[index]}표"
                            Action("$label 확정", at != null && !busy) { confirm = true }
                            if (confirm && at != null) AlertDialog(
                                onDismissRequest = { confirm = false },
                                title = { Text("약속을 확정할까요?") },
                                text = { Text("$label · ${at.shortDate()}") },
                                confirmButton = { TextButton({
                                    confirm = false
                                    submit("약속을 확정했습니다.", onConfirmed) {
                                        organize("$path/meeting") { put("at", at); put("option", index); put("pollId", poll.id) }
                                    }
                                }) { Text("확정") } },
                                dismissButton = { TextButton({ confirm = false }) { Text("취소") } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanTime(today: String, content: @Composable (String?) -> Unit) {
    var day by remember { mutableStateOf(today) }
    var time by remember { mutableStateOf("") }
    var picker by remember { mutableStateOf(false) }
    if (picker) TodoDatePicker(day, false, null, { picker = false }, "오늘", minDate = today) {
        day = it ?: today
        picker = false
    }
    Action("날짜 · $day") { picker = true }
    FeatureField(time, { time = it }, "한국 시간 · 예시 18:30", 5)
    val at = plannedAt(day, time)
    if (time.length == 5 && at == null) FeatureError("미래 시각을 입력하세요.")
    content(at)
}
