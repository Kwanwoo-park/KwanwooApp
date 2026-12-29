package com.kwanwoo.app.feature.notification

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.navigation.roomIdPattern
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.design.FeatureField
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable

internal val RemoteNotification.actionableRoom: String?
    get() = url?.takeIf {
        notiGroup == "CHAT" && readStatus == "UNREAD" && id > 0 && !targetId.isNullOrBlank() && roomIdPattern.matches(it)
    }

@Serializable
internal data class ChatAlertAction(
    val action: String,
    val notification: Long,
    val through: String?,
    val text: String? = null,
    val key: String? = null,
)

internal suspend fun KwanwooApi.handleChatAlert(
    source: RemoteNotification,
    reply: String? = null,
    key: Uuid? = null,
) {
    val room = requireNotNull(source.actionableRoom)
    val text = reply?.trim()
    require(text == null || (text.length in 1..255 && key != null))
    val action = if (text == null) "KW_READ" else "KW_REPLY"
    authorizedPost("/api/chat/rooms/$room/alert", ChatAlertAction(
        action, source.id, source.targetId, text, key?.toString(),
    ))
}

@Composable
internal fun ChatReplyDialog(
    source: RemoteNotification,
    current: Boolean,
    busy: Boolean,
    error: String?,
    dismiss: () -> Unit,
    send: (String, Uuid) -> Unit,
) {
    var reply by remember(source) { mutableStateOf("") }
    val text = reply.trim()
    val key = remember(source, text) { Uuid.random() }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text("채팅방에 답장") },
        text = {
            Column {
                Text(source.message)
                FeatureField(reply, { reply = it }, "답장 · 최대 255자", 255, !busy, multiline = true)
                if (!current) Text("알림이 변경됐습니다. 채팅방에서 최신 대화를 확인해 주세요.", color = MaterialTheme.colorScheme.error)
                else error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text("취소") } },
        confirmButton = {
            TextButton({ send(text, key) }, enabled = current && !busy && text.isNotEmpty()) { Text("전송") }
        },
    )
}
