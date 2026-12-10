package com.kwanwoo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.data.ChatPoll
import com.kwanwoo.app.data.ChatPollDraft
import com.kwanwoo.app.data.ChatRoomDetails
import com.kwanwoo.app.data.ChatRoomImage
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.chatRoomWebUrl
import com.kwanwoo.app.data.createGroupChat
import com.kwanwoo.app.data.createRoomPoll
import com.kwanwoo.app.data.loadCallAlertSetting
import com.kwanwoo.app.data.loadRoomDetails
import com.kwanwoo.app.data.loadRoomImages
import com.kwanwoo.app.data.loadRoomPolls
import com.kwanwoo.app.data.roomIdFromInvitation
import com.kwanwoo.app.data.setCallAlertSetting
import com.kwanwoo.app.data.setRoomMembership
import com.kwanwoo.app.data.voteInRoomPoll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun RoomMembershipDialog(
    api: KwanwooApi, joining: Boolean, onDismiss: () -> Unit,
    onComplete: (RemoteChatRoom?) -> Unit, onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var input by remember(joining) { mutableStateOf("") }
    var busy by remember(joining) { mutableStateOf(false) }
    var error by remember(joining) { mutableStateOf<String?>(null) }
    val roomId = if (joining) roomIdFromInvitation(input) else null
    val valid = if (joining) roomId != null else input.isNotBlank()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (joining) "채팅방 참여" else "단체 채팅방 만들기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FeatureField(input, { input = it }, if (joining) "초대 링크 또는 방 코드" else "채팅방 이름", if (joining) 2048 else 80, !busy)
                FeatureError(error)
            }
        },
        confirmButton = {
            TextButton(enabled = valid && !busy, onClick = {
                if (valid && !busy) scope.launch {
                    busy = true
                    error = null
                    try {
                        val room = if (joining && roomId != null) {
                            api.setRoomMembership(roomId, join = true)
                            val details = api.loadRoomDetails(roomId)
                            RemoteChatRoom(details.roomId, details.name)
                        } else {
                            val name = input.trim()
                            val before = api.loadChatRooms().mapTo(mutableSetOf()) { it.roomId }
                            val created = api.createGroupChat(name)
                            // Older servers return a database ID. Identify the newly visible room without confusing it with an existing one.
                            try {
                                val rooms = api.loadChatRooms()
                                if (created.roomId != null) rooms.firstOrNull { it.roomId == created.roomId }
                                else rooms.singleOrNull { it.roomId !in before && it.name == name }
                            } catch (exception: CancellationException) {
                                throw exception
                            } catch (_: Exception) {
                                null
                            }
                        }
                        onComplete(room)
                    } catch (exception: Exception) {
                        error = exception.requestError(if (joining) "채팅방에 참여하지 못했습니다" else "채팅방을 만들지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "처리 중…" else if (joining) "참여" else "만들기") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
}

internal enum class RoomFeature(val label: String) { DETAILS("참여자"), POLLS("일정 투표"), PHOTOS("주고받은 사진") }

@Composable
internal fun RoomFeaturesScreen(
    api: KwanwooApi, roomId: String, roomName: String, initial: RoomFeature, pollRevision: Int,
    onBack: () -> Unit, onShare: (String) -> Unit, onCall: () -> Unit, onLeave: () -> Unit,
    onMember: (RemoteMember) -> Unit, onUnauthorized: () -> Unit,
) {
    var tab by remember(roomId, initial) { mutableStateOf(initial) }
    var leaving by remember(roomId) { mutableStateOf(false) }
    var creatingPoll by remember(roomId) { mutableStateOf(false) }
    var localPollRevision by remember(roomId) { mutableIntStateOf(0) }
    FeaturePage("채팅방 상세", onBack, subtitle = roomName, trailing = if (tab == RoomFeature.POLLS) ({
        TextButton(onClick = { creatingPoll = true }) { Text("투표 만들기") }
    }) else null) {
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoomFeature.entries.forEach { feature -> FilterChip(tab == feature, { tab = feature }, label = { Text(feature.label) }) }
        }
        when (tab) {
            RoomFeature.DETAILS -> RoomDetails(api, roomId, onShare, onCall, { leaving = true }, onMember, onUnauthorized)
            RoomFeature.POLLS -> RoomPolls(api, roomId, pollRevision to localPollRevision, onUnauthorized)
            RoomFeature.PHOTOS -> RoomPhotos(api, roomId, onUnauthorized)
        }
    }
    if (leaving) ConfirmFeatureAction(
        "이 채팅방에서 나갈까요?",
        "마지막 참여자가 나가면 채팅방과 메시지가 삭제됩니다.",
        confirmLabel = "나가기", onDismiss = { leaving = false }, onUnauthorized = onUnauthorized,
        action = { api.setRoomMembership(roomId, join = false) }, onSuccess = onLeave,
    )
    if (creatingPoll) CreatePollDialog(api, roomId, { creatingPoll = false }, { creatingPoll = false; localPollRevision++ }, onUnauthorized)
}

@Composable
private fun RoomDetails(
    api: KwanwooApi, roomId: String, onShare: (String) -> Unit, onCall: () -> Unit, onLeave: () -> Unit,
    onMember: (RemoteMember) -> Unit, onUnauthorized: () -> Unit,
) {
    var details by remember(roomId) { mutableStateOf<ChatRoomDetails?>(null) }
    var error by remember(roomId) { mutableStateOf<String?>(null) }
    var retry by remember(roomId) { mutableIntStateOf(0) }
    LaunchedEffect(roomId, retry) {
        error = null
        try {
            details = api.loadRoomDetails(roomId)
        } catch (exception: Exception) {
            error = exception.requestError("채팅방 정보를 불러오지 못했습니다", onUnauthorized)
        }
    }
    FeatureForm {
        FeatureError(error) { retry++ }
        val room = details
        if (room == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (room != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("참여자 ${room.participants.size}명", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { retry++ }) { Text("새로고침") }
            }
            room.participants.forEach { member ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = member.email.isNotBlank()) {
                        onMember(RemoteMember(email = member.email, name = member.name, profile = member.profile.orEmpty()))
                    }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Avatar(member.name, Modifier.size(40.dp), imageUrl = member.profile?.absoluteServerUrl())
                    Text(member.name + if (member.me) " (나)" else "")
                }
            }
            HorizontalDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val directRoom = Regex("""[^\s@]+@[^\s@]+ [^\s@]+@[^\s@]+""").matches(room.name)
                if (!directRoom) TextButton(onClick = { onShare(chatRoomWebUrl(roomId)) }) { Text("초대 링크 공유") }
                if (room.participants.size >= 2) TextButton(onClick = onCall) { Text("음성·영상 통화") }
                TextButton(onClick = onLeave) { Text("방 나가기", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
internal fun AudioCallSetting(api: KwanwooApi, onUnauthorized: () -> Unit, onNotificationPermission: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(api, retry) {
        try {
            error = null
            enabled = api.loadCallAlertSetting().enabled
        } catch (exception: Exception) {
            error = exception.requestError("통화 알림 설정을 불러오지 못했습니다", onUnauthorized)
        }
    }
    fun change(value: Boolean) {
        if (enabled == value || busy) return
        busy = true
        error = null
        scope.launch {
            try {
                enabled = api.setCallAlertSetting(value).enabled
                if (enabled == true) onNotificationPermission?.invoke()
            } catch (exception: Exception) {
                error = exception.requestError("통화 알림 설정을 바꾸지 못했습니다", onUnauthorized)
            } finally {
                busy = false
            }
        }
    }
    PreferenceSwitch("통화 알림", enabled, !busy, "허용", "미허용", ::change)
    if (enabled == true && onNotificationPermission != null) {
        TextButton(onClick = onNotificationPermission) { Text("기기 통화 알림 허용") }
    }
    FeatureError(error) { retry++ }
}

@Composable
private fun RoomPhotos(api: KwanwooApi, roomId: String, onUnauthorized: () -> Unit) {
    var revision by remember(roomId) { mutableIntStateOf(0) }
    val cursors = remember(roomId, revision) { mutableMapOf<Int, Long>() }
    var loaded by remember(roomId, revision) { mutableStateOf(emptyList<ChatRoomImage>()) }
    var preview by remember(roomId) { mutableStateOf<ChatPhotoSelection?>(null) }
    TextButton(onClick = { revision++ }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("사진 새로고침") }
    FeaturePager(remember(roomId, revision) { FeaturePagerState() }, "주고받은 사진이 없습니다", onUnauthorized, key = { it.id }, load = { page ->
        val response = api.loadRoomImages(roomId, cursors[page])
        val next = response.nextCursor?.takeIf { it != cursors[page] }?.let {
            cursors[page + 1] = it
            page + 1
        }
        FeatureItems(response.images, next)
    }, onLoaded = { loaded = it }) { photo ->
        Row(
            Modifier.fillMaxWidth().clickable {
                preview = ChatPhotoSelection(loaded.map { it.imgSrc.absoluteServerUrl() }, loaded.indexOfFirst { it.id == photo.id })
            }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AsyncImage(photo.imgSrc.absoluteServerUrl(), "공유 사진", Modifier.size(82.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            Column {
                Text(photo.senderName)
                Text(photo.sentAt.replace('T', ' ').take(16), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    preview?.let { ChatPhotoGallery(it) { preview = null } }
}

@Composable
private fun RoomPolls(api: KwanwooApi, roomId: String, remoteRevision: Pair<Int, Int>, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var polls by remember(roomId) { mutableStateOf<List<ChatPoll>?>(null) }
    var revision by remember(roomId) { mutableIntStateOf(0) }
    var voting by remember(roomId) { mutableStateOf(false) }
    var error by remember(roomId) { mutableStateOf<String?>(null) }
    LaunchedEffect(roomId, revision, remoteRevision) {
        error = null
        try {
            polls = api.loadRoomPolls(roomId)
        } catch (exception: Exception) {
            error = exception.requestError("채팅방 투표를 불러오지 못했습니다", onUnauthorized)
        }
    }
    FeatureForm {
        TextButton(onClick = { revision++ }) { Text("새로고침") }
        FeatureError(error)
        if (polls == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (polls?.isEmpty() == true) Text("등록된 투표가 없습니다")
        polls.orEmpty().forEach { poll ->
            Text(poll.title, style = MaterialTheme.typography.titleMedium)
            Text(if (poll.closed) "종료됨" else "${poll.endsAt.replace('T', ' ').take(16)}까지", style = MaterialTheme.typography.labelMedium)
            poll.options.forEachIndexed { index, option ->
                val enabled = !poll.closed && !voting && poll.myChoice != index
                val vote: () -> Unit = {
                    if (enabled && !voting) scope.launch {
                        voting = true
                        error = null
                        try {
                            api.voteInRoomPoll(roomId, poll.id, index)
                            revision++
                        } catch (exception: Exception) {
                            error = exception.requestError("투표하지 못했습니다", onUnauthorized)
                        } finally {
                            voting = false
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = vote), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = poll.myChoice == index, onClick = null, enabled = !poll.closed, modifier = Modifier.padding(end = 8.dp))
                    Text(option, Modifier.weight(1f).padding(vertical = 8.dp))
                    Text("${poll.counts.getOrNull(index) ?: 0}표")
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun CreatePollDialog(api: KwanwooApi, roomId: String, onDismiss: () -> Unit, onSaved: () -> Unit, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var options by remember { mutableStateOf("") }
    var duration by remember { mutableIntStateOf(24) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val choices = options.lines().map(String::trim).filter(String::isNotEmpty)
    val valid = title.isNotBlank() && choices.size in 2..5 && choices.distinct().size == choices.size && choices.all { it.length <= 80 }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("채팅방 투표 만들기") },
        text = {
            Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FeatureField(title, { title = it }, "질문", 100, !busy)
                FeatureField(options, { options = it }, "선택지 (2~5개, 한 줄에 하나씩)", 410, !busy, multiline = true)
                FeatureChoice(pollDuration(duration), listOf(1, 24, 168), ::pollDuration, !busy) { duration = it }
                if (choices.isNotEmpty() && (choices.any { it.length > 80 } || choices.distinct().size != choices.size)) {
                    Text("선택지는 중복 없이 각각 80자 이하로 입력하세요.", color = MaterialTheme.colorScheme.error)
                }
                FeatureError(error)
            }
        },
        confirmButton = {
            Button(enabled = !busy && valid, onClick = {
                if (!busy && valid) scope.launch {
                    busy = true
                    error = null
                    try {
                        api.createRoomPoll(roomId, ChatPollDraft(title.trim(), choices, duration))
                        onSaved()
                    } catch (exception: Exception) {
                        error = exception.requestError("투표를 만들지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text("등록") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
}

private fun pollDuration(hours: Int): String = if (hours == 1) "1시간" else "${hours / 24}일"
