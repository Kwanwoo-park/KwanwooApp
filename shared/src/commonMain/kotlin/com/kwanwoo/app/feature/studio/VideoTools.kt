package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import com.kwanwoo.app.core.navigation.roomIdPattern
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.data.todoChanged
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.ui.RemotePanel
import kotlin.uuid.Uuid
import kotlinx.serialization.json.*

internal fun videoSecond(input: String, duration: Int?): Int? =
    input.toIntOrNull()?.takeIf { it in 0..3_599_999 && (duration == null || it <= duration) }

internal suspend fun KwanwooApi.recordScene(id: Long, at: Int, body: String, task: Boolean) {
    val text = body.trim()
    require(id > 0 && at in 0..3_599_999 && text.isNotEmpty() && text.length <= if (task) 255 else 8_000)
    studio("/videos/$id/notes", "POST", buildJsonObject {
        put("at", at)
        put("body", text)
        put("task", task)
    })
    if (task) todoChanged()
}

// Retain the UUID until the same share is acknowledged. A second intentional send gets a fresh ID.
internal class VideoShare {
    private val pending = mutableMapOf<Triple<Long, Int, String>, String>()

    suspend fun send(api: KwanwooApi, id: Long, at: Int, room: String) {
        require(id > 0 && at in 0..3_599_999 && roomIdPattern.matches(room))
        val key = Triple(id, at, room)
        val messageId = pending.getOrPut(key) { Uuid.random().toString() }
        api.studio("/videos/$id/share", "POST", buildJsonObject {
            put("at", at)
            put("room", room)
            put("messageId", messageId)
        })
        pending.remove(key)
    }
}

private enum class Tool(val title: String) {
    NOTE("장면 기록"), SHARE("채팅 공유")
}

@Composable
internal fun RemotePanel.VideoTools(
    id: Long, duration: Int?, position: () -> Int, live: Boolean = false, play: (Int) -> Unit,
) {
    var tool by remember(id) { mutableStateOf(Tool.NOTE) }
    var seconds by remember(id) { mutableStateOf(position().toString()) }
    var note by remember(id) { mutableStateOf("") }
    val share = remember(id) { VideoShare() }
    val at = videoSecond(seconds, duration)
    Strip {
        Tool.entries.forEach { option ->
            FilterChip(tool == option, { tool = option; message = "" }, { Text(option.title) }, enabled = !busy)
        }
    }
    Status()
    FeatureField(seconds, { seconds = it.filter(Char::isDigit) }, "영상 시점 (초)", 7, !busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    if (at == null) Text("0~${duration ?: 3_599_999}초 사이로 입력해 주세요.", color = MaterialTheme.colorScheme.error)
    Strip {
        if (live) Action("현재 시점 가져오기", !busy) { seconds = position().toString() }
        Action("이 시점 재생", at != null && !busy) { at?.let(play) }
    }
    when (tool) {
        Tool.NOTE -> {
            FeatureField(note, { note = it }, "나만 볼 내용", 8000, !busy, multiline = true)
            Text("메모는 8,000자, 개인 할 일은 255자까지 저장할 수 있어요.", style = MaterialTheme.typography.bodySmall)
            Strip {
                for (task in listOf(false, true)) {
                    val target = if (task) "개인 할 일" else "내 메모"
                    Action("${target}에 저장", !busy && at != null && note.isNotBlank() && (!task || note.trim().length <= 255)) {
                        val stamp = at ?: return@Action
                        val text = note
                        submit("${stamp}초 장면을 ${target}에 저장했습니다.", { note = "" }) {
                            recordScene(id, stamp, text, task)
                        }
                    }
                }
            }
        }
        Tool.SHARE -> Load("rooms", { studio("/rooms").jsonArray }) { rooms ->
            if (rooms.isEmpty()) Text("참여 중인 채팅방이 없습니다.")
            rooms.forEach { item ->
                val room = item.jsonObject
                val name = room.str("name")
                ConfirmButton("$name 방에 공유", "$name 방에 ${at}초부터 재생되는 링크를 보낼까요?", !busy && at != null) {
                    val stamp = at ?: return@ConfirmButton
                    submit("채팅방에 공유했습니다.") { share.send(this, id, stamp, room.str("id")) }
                }
            }
        }
    }
}
