package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kwanwoo.app.data.IncomingCall
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.chatRoomWebUrl
import com.kwanwoo.app.data.rejectIncomingCall
import com.kwanwoo.app.data.roomIdFromInvitation
import io.ktor.http.Url
import kotlinx.coroutines.launch

internal data class VoiceCall(val roomId: String, val acceptCallId: String? = null)

@Composable
internal fun VoiceCallWindow(api: KwanwooApi, call: VoiceCall, onClose: () -> Unit, onUnauthorized: () -> Unit) {
    var token by remember(call) { mutableStateOf<String?>(null) }
    var error by remember(call) { mutableStateOf<String?>(null) }
    var retry by remember(call) { mutableIntStateOf(0) }
    var loadingPage by remember(call) { mutableStateOf(true) }
    LaunchedEffect(call, retry) {
        token = null
        error = null
        loadingPage = true
        try {
            token = api.chatWebAccessToken(call.roomId)
        } catch (exception: Exception) {
            error = exception.requestError("음성 통화에 연결하지 못했습니다", onUnauthorized)
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            FeaturePage("음성 통화", onClose) {
                if (error != null) Column(Modifier.padding(16.dp)) { FeatureError(error) { retry++ } }
                if (error == null && loadingPage) LinearProgressIndicator(Modifier.fillMaxWidth())
                val accessToken = token
                if (accessToken != null && error == null) key(call, retry) {
                    CallWebContent(
                        chatRoomWebUrl(call.roomId, call.acceptCallId), accessToken, Modifier.fillMaxSize(),
                        onReady = { loadingPage = false },
                        onError = { loadingPage = false; error = it },
                    )
                }
            }
        }
    }
}

@Composable
internal fun IncomingCallDialog(
    api: KwanwooApi, call: IncomingCall, onAccept: () -> Unit, onDismiss: () -> Unit, onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var rejecting by remember(call.callId) { mutableStateOf(false) }
    var error by remember(call.callId) { mutableStateOf<String?>(null) }
    val caller = call.senderName?.takeIf { it.isNotBlank() } ?: call.senderEmail ?: "채팅방 참여자"
    AlertDialog(
        onDismissRequest = { if (!rejecting) onDismiss() },
        title = { Text("음성 통화 요청") },
        text = {
            Column {
                Text("${caller}님이 음성 통화를 요청했어요.")
                FeatureError(error)
            }
        },
        confirmButton = { TextButton(onClick = onAccept, enabled = !rejecting) { Text("받기") } },
        dismissButton = {
            TextButton(enabled = !rejecting, onClick = {
                if (!rejecting) scope.launch {
                    rejecting = true
                    try {
                        api.rejectIncomingCall(call.callId)
                        onDismiss()
                    } catch (exception: Exception) {
                        error = exception.requestError("통화를 거절하지 못했습니다", onUnauthorized)
                    } finally {
                        rejecting = false
                    }
                }
            }) { Text("거절") }
        },
    )
}

@Composable
internal expect fun CallWebContent(url: String, token: String, modifier: Modifier, onReady: () -> Unit, onError: (String) -> Unit)

@Composable
internal expect fun rememberShareLink(): (String) -> Unit

internal val callHost = Url(KwanwooApi.BASE_URL).host

internal fun isVoicePage(url: String?, intendedUrl: String): Boolean {
    val address = url?.takeIf { it.startsWith("https://") } ?: return false
    val room = roomIdFromInvitation(address) ?: return false
    return room == roomIdFromInvitation(intendedUrl)
}

internal fun voiceAccessCookie(token: String): String = "access_token=$token; Path=/; Secure; HttpOnly; SameSite=Strict"

internal const val closeVoicePage = "window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: false }));"
internal val voicePageStyle = """
    (() => {
      const style = document.createElement('style');
      style.textContent = '.chat-room-container,.chat-room-controls,.chat-send-feedback,#chat-reply-draft,'
          + '#chat-details-open,.chat-room-header a,body > footer { display:none !important; }';
      document.head.appendChild(style);
      const marker = document.getElementById('audio-call-start');
      if (!marker) {
        const notice = document.createElement('p');
        notice.textContent = '채팅방에 두 명 이상 참여하면 음성 통화를 시작할 수 있습니다.';
        notice.style.margin = '16px';
        document.body.appendChild(notice);
      }
    })();
""".trimIndent()
