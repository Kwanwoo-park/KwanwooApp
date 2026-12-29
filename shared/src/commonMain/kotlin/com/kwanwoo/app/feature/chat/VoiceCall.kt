package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.StopScreenShare
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun VoiceCallWindow(calls: CallController, onUnauthorized: () -> Unit, openChat: suspend (CallSession) -> Unit) {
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
                CallScreen(calls, session, onClose, if (call.acceptCallId == null) calls::retry else null, onUnauthorized, openChat)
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
internal fun CallChatBar(session: CallSession, restore: () -> Unit, end: () -> Unit) {
    val focus = LocalFocusManager.current
    Surface(color = callBackground, contentColor = Color.White) {
        Row(
            Modifier.fillMaxWidth().displayCutoutPadding().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClickLabel = "통화 화면으로 돌아가기") {
                    focus.clearFocus()
                    restore()
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val peer = session.peers.values.firstOrNull { it.state == PeerState.CONNECTED }
                if (session.video && peer != null) key(peer.email) {
                    session.media.Video(peer.email, Modifier.size(60.dp, 48.dp))
                } else Icon(Icons.Default.Fullscreen, null, Modifier.padding(horizontal = 8.dp))
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text("통화 화면", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (session.sharing) "화면 공유 중" else session.status, color = callAccent,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (session.listenOnly) {
                Text("듣기만", color = callAccent, style = MaterialTheme.typography.labelMedium)
            } else IconButton(onClick = session::toggleMic) {
                Icon(if (session.micOn) Icons.Default.Mic else Icons.Default.MicOff, if (session.micOn) "음소거" else "마이크 켜기")
            }
            if (session.sharing) {
                IconButton(onClick = session.media::stopSharing) { Icon(Icons.AutoMirrored.Filled.StopScreenShare, "화면 공유 중지") }
            } else if (session.video && !session.listenOnly) {
                IconButton(onClick = session::toggleCamera) {
                    Icon(if (session.cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                        if (session.cameraOn) "영상 끄기" else "영상 켜기")
                }
            }
            FilledIconButton(
                onClick = end, colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = Color(0xFFDA3847), contentColor = Color.White),
            ) { Icon(Icons.Default.CallEnd, "통화 종료") }
        }
    }
}

@Composable
private fun CallScreen(
    calls: CallController, session: CallSession, onClose: () -> Unit, onRetry: (() -> Unit)?,
    onUnauthorized: () -> Unit, openChat: suspend (CallSession) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var opening by remember(session) { mutableStateOf(false) }
    var chatError by remember(session) { mutableStateOf<String?>(null) }
    Surface(Modifier.fillMaxSize(), color = callBackground, contentColor = Color.White) {
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val ended = session.ended != null
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(session.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (session.ready && !ended) TextButton(enabled = !opening, onClick = {
                    if (opening) return@TextButton
                    opening = true
                    chatError = null
                    scope.launch {
                        try { openChat(session) }
                        catch (error: Exception) { chatError = error.requestError("채팅방을 열지 못했습니다.", onUnauthorized) }
                        finally { opening = false }
                    }
                }) {
                    Icon(Icons.Default.ChatBubbleOutline, null, tint = callAccent)
                    Spacer(Modifier.width(6.dp))
                    Text(if (opening) "여는 중…" else "채팅", color = callAccent)
                }
            }
            if (!ended) chatError?.let { Text(it, color = Color(0xFFFFCA8B), textAlign = TextAlign.Center) }
            Text(session.status, Modifier.padding(vertical = 6.dp), callAccent, textAlign = TextAlign.Center)
            if (!ended) CallQuality(calls, session, onUnauthorized)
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
                        if (!session.listenOnly) {
                            CallButton(if (session.micOn) "음소거" else "마이크 켜기",
                                if (session.micOn) Icons.Default.Mic else Icons.Default.MicOff, !session.micOn, session::toggleMic)
                        }
                        if (session.media.supportsSpeakerSwitch) {
                            CallButton("스피커", if (session.loudspeaker) Icons.AutoMirrored.Filled.VolumeUp else Icons.Default.PhoneInTalk,
                                session.loudspeaker, session::toggleSpeaker)
                        }
                        if (session.video && !session.listenOnly && !session.sharing) {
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
private fun CallQuality(calls: CallController, session: CallSession, onUnauthorized: () -> Unit) {
    val sample = session.quality ?: return
    fun label(value: CallEvent.Quality) = callQualityLabel(value.rttMs.toDouble(), value.lossPercent).orEmpty()
    if (!calls.canRecordQuality(session)) {
        Text(label(sample), color = callAccent)
        return
    }
    var pending by remember(session) { mutableStateOf<CallEvent.Quality?>(null) }
    var saved by remember(session) { mutableStateOf(false) }
    LaunchedEffect(saved) { if (saved) { delay(2500); saved = false } }
    TextButton(enabled = !saved, onClick = { pending = sample }) {
        Text(if (saved) "통화 품질 기록 완료" else label(sample) + " · 품질 기록", color = callAccent)
    }
    // A new measurement may arrive while the user reviews the previous one.
    pending?.let { selected ->
        ConfirmAction(
            title = "통화 품질을 기록할까요?",
            message = "${label(selected)}\n이 측정값만 서버로 전송해 내 통화 기록에 남깁니다.",
            confirmLabel = "기록하기",
            onDismiss = { pending = null },
            onUnauthorized = onUnauthorized,
            action = { calls.recordQuality(session, selected) },
            onSuccess = { pending = null; saved = true },
        )
    }
}

@Composable
private fun CallOptions(session: CallSession) {
    if (session.media.systemOutputOnly) {
        Text("듣기만 · 소리 출력은 기기에서 변경할 수 있어요.", color = callAccent)
        return
    }
    var picker by remember(session) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = { picker = true }) { Text("오디오 장치", color = callAccent) }
        if (session.listenOnly) {
            Text("듣기만", color = callAccent)
        } else if (session.sharing) {
            TextButton(onClick = session.media::stopSharing) { Text("화면 공유 중지", color = Color(0xFFFFCA8B)) }
        } else if (session.video) session.media.ShareControl()
    }
    if (picker) AudioDevicePicker(session.media, session.listenOnly, session::selectDevice) { picker = false }
}

@Composable
internal fun AudioDevicePicker(
    media: CallMedia, outputOnly: Boolean, select: (String) -> Unit, close: () -> Unit,
) {
    var devices by remember(media) { mutableStateOf(media.audioDevices()) }
    // Refresh only while the picker is open. Headsets may be added or removed by the OS at any time.
    LaunchedEffect(media) {
        while (true) {
            delay(1_000)
            devices = media.audioDevices()
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("오디오 장치") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (input in listOf(true, false)) {
                    if (input && outputOnly) continue
                    Text(if (input) "마이크" else "소리 출력", style = MaterialTheme.typography.titleSmall)
                    val options = devices.filter { it.input == input }
                    if (options.isEmpty()) Text("사용 가능한 장치가 없습니다.")
                    for (device in options) {
                        TextButton(onClick = {
                            select(device.id)
                            close()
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
        confirmButton = { TextButton(onClick = close) { Text("닫기") } },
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
    if (session.listenOnly && participants.isEmpty()) {
        Icon(Icons.AutoMirrored.Filled.VolumeUp, "듣기만", Modifier.size(64.dp), tint = callAccent)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val count = participants.size + if (session.listenOnly) 0 else 1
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
            if (!session.listenOnly) item(key = "local-preview") {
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
    api: KwanwooApi, call: IncomingCall, onAccept: (listenOnly: Boolean) -> Unit, onDismiss: () -> Unit, onUnauthorized: () -> Unit,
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
        confirmButton = {
            Row {
                TextButton(onClick = { onAccept(true) }, enabled = !rejecting) { Text("듣기만") }
                TextButton(onClick = { onAccept(false) }, enabled = !rejecting) { Text("받기") }
            }
        },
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
