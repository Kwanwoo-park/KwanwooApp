package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun VoiceCallWindow(calls: CallController) {
    val call = calls.request ?: return
    val onClose = calls::end
    val video = call.video
    if (video == null) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(call.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (useCamera in listOf(false, true)) {
                        FilledTonalButton(onClick = { calls.choose(useCamera) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(if (useCamera) Icons.Default.Videocam else Icons.Default.Call, null)
                            Spacer(Modifier.width(10.dp))
                            Text(callMediaLabel(useCamera))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onClose) { Text("취소") } },
        )
        return
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        key(call, calls.attempt) {
            val session = calls.session
            if (session == null || (!session.ready && session.ended == null)) {
                val media = rememberCallMedia()
                LaunchedEffect(call) { calls.start(call, media) }
            }
            if (session != null) {
                CallScreen(session, onClose, onRetry = if (call.acceptCallId == null) calls::retry else null)
            }
        }
    }
}

@Composable
internal fun CompactCall(session: CallSession?, visible: Boolean) {
    Box(Modifier.fillMaxSize().background(callBackground), contentAlignment = Alignment.Center) {
        val remote = session?.peers?.values?.firstOrNull { it.state == PeerState.CONNECTED }
        if (visible && session != null && session.ready && session.video && remote != null) {
            session.media.Video(remote.email, Modifier.fillMaxSize())
        } else {
            Text(if (session?.ended != null || session == null) "통화 종료" else "통화 중", color = Color.White)
        }
    }
}

private val callBackground = Color(0xFF101721)
private val tileBackground = Color(0xFF263344)
private val callAccent = Color(0xFFB9E6DA)

@Composable
private fun CallScreen(session: CallSession, onClose: () -> Unit, onRetry: (() -> Unit)?) {
    Surface(Modifier.fillMaxSize(), color = callBackground, contentColor = Color.White) {
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(session.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(session.status, Modifier.padding(vertical = 6.dp), callAccent, textAlign = TextAlign.Center)
            session.quality?.let {
                Text("왕복 " + it.rttMs + "ms · 손실 " + (it.lossPercent * 10).toInt()/10.0 + "%", color = callAccent)
            }
            val ended = session.ended != null
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    ended -> Icon(Icons.Default.CallEnd, null, Modifier.size(64.dp), tint = Color.LightGray)
                    !session.ready -> CircularProgressIndicator(color = callAccent)
                    else -> ParticipantGrid(session)
                }
            }
            if (ended) {
                if (onRetry != null) TextButton(onClick = onRetry) { Text("다시 걸기", color = callAccent) }
                Button(onClick = onClose) { Text("닫기") }
            } else {
                session.warning?.let { Text(it, color = Color(0xFFFFCA8B), textAlign = TextAlign.Center) }
                if (session.ready) CallOptions(session)
                Row(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    if (session.ready) {
                        CallButton(if (session.micOn) "음소거" else "마이크 켜기",
                            if (session.micOn) Icons.Default.Mic else Icons.Default.MicOff, !session.micOn, session::toggleMic)
                        CallButton("스피커", if (session.loudspeaker) Icons.AutoMirrored.Filled.VolumeUp else Icons.Default.PhoneInTalk,
                            session.loudspeaker, session::toggleSpeaker)
                        if (session.video && !session.sharing) {
                            CallButton(if (session.cameraOn) "영상 끄기" else "영상 켜기",
                                if (session.cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                !session.cameraOn, session::toggleCamera)
                            CallButton("전환", Icons.Default.FlipCameraIos, false, session.media::switchCamera, session.cameraOn)
                        }
                    }
                    CallButton("종료", Icons.Default.CallEnd, false, onClose, hangUp = true)
                }
            }
        }
    }
}

@Composable
private fun CallOptions(session: CallSession) {
    var picker by remember(session) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = { picker = true }) { Text("오디오 장치", color = callAccent) }
        if (session.sharing) {
            TextButton(onClick = session.media::stopSharing) { Text("화면 공유 중지", color = Color(0xFFFFCA8B)) }
        } else if (session.video) session.media.ShareControl()
    }
    if (!picker) return
    var devices by remember { mutableStateOf(session.media.audioDevices()) }
    // Refresh only while the picker is open. Headsets may be added or removed by the OS at any time.
    LaunchedEffect(session) {
        while (true) {
            delay(1_000)
            devices = session.media.audioDevices()
        }
    }
    AlertDialog(
        onDismissRequest = { picker = false },
        title = { Text("오디오 장치") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (input in listOf(true, false)) {
                    Text(if (input) "마이크" else "소리 출력", style = MaterialTheme.typography.titleSmall)
                    for (device in devices.filter { it.input == input }) {
                        TextButton(onClick = {
                            session.selectDevice(device.id)
                            picker = false
                        }, modifier = Modifier.fillMaxWidth()) {
                            RadioButton(selected = device.selected, onClick = null)
                            Spacer(Modifier.width(10.dp))
                            Text(device.label, Modifier.weight(1f))
                        }
                    }
                }
                Text("이어폰과 블루투스는 마이크와 소리 출력이 함께 바뀔 수 있습니다.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { picker = false }) { Text("닫기") } },
    )
}

@Composable
private fun RowScope.CallButton(
    label: String, icon: ImageVector, selected: Boolean, action: () -> Unit, enabled: Boolean = true, hangUp: Boolean = false,
) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        val color = when {
            hangUp -> Color(0xFFDA3847)
            selected -> callAccent
            else -> tileBackground
        }
        FilledIconButton(
            onClick = action, enabled = enabled, modifier = Modifier.size(48.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = color,
                contentColor = if (selected) callBackground else Color.White),
        ) { Icon(icon, label) }
        Text(label, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ParticipantGrid(session: CallSession) {
    val participants = session.peers.values.filter { it.active }.sortedBy { it.email }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val count = participants.size + 1
        val columns = if (count >= 3 || (count == 2 && maxWidth > maxHeight)) 2 else 1
        val rows = ((count + columns - 1) / columns).coerceAtMost(3)
        val tileHeight = ((maxHeight - 8.dp * (rows - 1)) / rows).coerceAtLeast(130.dp)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns), verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(participants, key = { it.email }) { peer ->
                val suffix = when (peer.state) {
                    PeerState.CONNECTING -> " · 연결 중"
                    PeerState.RECOVERING -> " · 재연결 중"
                    else -> ""
                }
                Participant(session.media, peer.email, peer.name + suffix + peer.mediaStatus, session.video && peer.state == PeerState.CONNECTED,
                    Modifier.height(tileHeight))
            }
            item(key = "local-preview") {
                val label = (if (session.sharing) "화면 공유 중" else "나") + (if (session.micOn) "" else " · 음소거")
                Participant(session.media, null, label, session.cameraOn && !session.sharing,
                    Modifier.height(tileHeight))
            }
        }
    }
}

@Composable
private fun Participant(media: CallMedia, peer: String?, name: String, video: Boolean, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(tileBackground), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (video) media.Video(peer, Modifier.fillMaxSize())
            else Box(Modifier.size(70.dp).background(callAccent, CircleShape), contentAlignment = Alignment.Center) {
                Text(name.take(1), color = callBackground, style = MaterialTheme.typography.headlineMedium)
            }
        }
        Text(name, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun IncomingCallDialog(
    api: KwanwooApi, call: IncomingCall, onAccept: () -> Unit, onDismiss: () -> Unit, onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var rejecting by remember(call.callId) { mutableStateOf(false) }
    var error by remember(call.callId) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!rejecting) onDismiss() },
        title = { Text("${call.mediaLabel} 요청") },
        text = {
            Column {
                Text(call.invitationMessage)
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
internal expect fun rememberShareLink(): (String) -> Unit
