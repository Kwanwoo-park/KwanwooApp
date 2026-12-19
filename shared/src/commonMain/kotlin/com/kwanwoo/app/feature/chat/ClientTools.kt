package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.core.network.ApiException
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours

@Composable
internal fun ClientTools(api: KwanwooApi, session: ChatSession? = null, join: (VoiceCall) -> Unit = {}) {
    val client = api.chatClient
    if (!client.available) return
    var open by remember(session) { mutableStateOf(false) }
    var hint by remember(session) { mutableStateOf("") }
    if (session != null) {
        val composer = session.composer
        LaunchedEffect(session) {
            snapshotFlow { composer.value.text }.drop(1).conflate().collect {
                if (it.isNotBlank()) {
                    runCatching { api.authorizedPost("/api/chat/rooms/" + composer.roomId + "/typing", emptyMap<String,String>()) }
                    delay(2200)
                }
            }
        }
        LaunchedEffect(session, hint) { if (hint.isNotBlank()) { delay(4000); hint = "" } }
        LaunchedEffect(session, client) {
            client.changes.collect { e ->
                if (e.roomId == composer.roomId || e.action == "RESET") {
                    when (e.action) {
                        "TYPING" -> hint = (e.actor ?: "상대방") + "님이 입력 중…"
                        "READ" -> if (!e.mine) hint = (e.actor ?: "상대방") + "님이 읽었습니다"
                        "DRAFT" -> hint = "서버 초안이 변경됐습니다"
                        "REACTION" -> hint = "메시지 반응이 변경됐습니다"
                        "SEND_FAILED" -> if (composer.value.pending?.request?.id == e.id) hint = "전송 실패 · 다시 시도해 주세요"
                        "ACK" -> if (composer.value.pending?.request?.id == e.id && e.id != null) {
                            runCatching { session.history.confirm(api.loadChatReference(composer.roomId, e.id).message) }
                        }
                    }
                    try { session.history.applyRemote(e) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { session.reconnect() }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { open = true }) { Text("파일 · 초안 · 통화") }
            Text(hint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    } else {
        TextButton(onClick = { open = true }) {
            Text(if (client.release?.notice.isNullOrBlank()) "내 기기" else "내 기기 •")
        }
    }
    if (open) ClientDialog(api, session, { open = false }, join)
}

private fun date(ms: Long) = (Instant.fromEpochMilliseconds(ms) + 9.hours).toString().replace('T',' ').take(16) + " KST"

@Composable
private fun ClientDialog(api: KwanwooApi, session: ChatSession?, close: () -> Unit, join: (VoiceCall) -> Unit) {
    val room = session?.composer?.roomId
    val path = "/api/chat/rooms/" + room
    val client = api.chatClient
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var settings by remember { mutableStateOf(client.current) }
    var entries by remember { mutableStateOf(emptyList<ActiveCall>()) }
    var titles by remember { mutableStateOf(emptyMap<String, String>()) }
    var history by remember { mutableStateOf(emptyList<CloudCall>()) }
    var files by remember { mutableStateOf(emptyList<RoomFile>()) }
    var draft by remember { mutableStateOf(CloudDraft("", 0)) }
    var online by remember { mutableStateOf(emptyList<String>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(if (session == null) 1 else 0) }
    var revoke by remember { mutableStateOf<ChatDevice?>(null) }

    fun runTask(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try { block() }
            catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                message = if (e is ApiException && e.statusCode == 409) "다른 기기에서 변경했습니다. 새로고침 후 확인하세요."
                else "처리하지 못했습니다. 연결 상태를 확인하고 다시 시도하세요."
            } finally { busy = false }
        }
    }

    fun reload() = runTask {
        client.register()
        settings = client.current
        if (room != null) {
            entries = api.authorizedGet(path + "/active-call").body()
            online = api.authorizedGet(path + "/online").body()
            draft = api.authorizedGet(path + "/draft").body()
            files = api.authorizedGet(path + "/files").body()
        }
        titles = api.loadChatRooms().associate { it.roomId to it.shareName }
        history = api.authorizedGet("/api/chat/client/calls").body()
        client.release = api.authorizedGet("/api/chat/client/release").body()
    }

    fun save(value: String) = runTask {
        draft = api.authorizedRequest(path + "/draft", HttpMethod.Put) {
            setBody(CloudDraft(value, draft.revision))
        }.body()
        message = "초안을 반영했습니다."
    }

    val transfers = rememberTransfers({ name, size, source ->
        busy = true
        try {
            api.sendRoomFile(requireNotNull(room), name, size, source) { message = "전송 " + (it * 100 / size) + "%" }
            files = api.authorizedGet(path + "/files").body()
            message = "전송했습니다."
        } finally { busy = false }
    }, { file, sink ->
        busy = true
        try {
            api.downloadRoomFile(requireNotNull(room), file, sink) { message = "저장 " + (it * 100 / file.size) + "%" }
            message = "파일을 받았습니다."
        } finally { busy = false }
    }, { message = it })

    LaunchedEffect(room) { reload() }
    Dialog(onDismissRequest = { if (!busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(.91f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("채팅 설정", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(enabled = !busy, onClick = { reload() }) { Text("새로고침") }
                    TextButton(enabled = !busy, onClick = close) { Text("닫기") }
                }
                Row {
                    listOf("대화방","내 기기","통화","진단").forEachIndexed { index, title ->
                        if (index > 0 || room != null) TextButton(onClick = { tab = index }, enabled = index != tab) { Text(title) }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
                key(tab) {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                        when (tab) {
                            0 -> {
                                item { Text("온라인 · " + online.joinToString().ifBlank { "공개한 참여자 없음" }) }
                                items(entries) { call ->
                                    Text(callMediaLabel(call.video) + " · " + call.joined.joinToString())
                                    Button(enabled = !busy, onClick = {
                                        close()
                                        join(VoiceCall(requireNotNull(room), call.id, call.video, if (call.takeover) "TAKEOVER" else "JOIN"))
                                    }) { Text(if (call.takeover) "이 기기로 이어받기" else "진행 중인 통화 참여") }
                                }
                                item {
                                    Text("서버 초안 · 직접 저장한 텍스트만 30일 보관")
                                    Text(draft.content.ifBlank { "저장된 초안 없음" }, maxLines = 3)
                                    Row {
                                        TextButton(enabled = !busy && !session?.composer?.value?.text.isNullOrBlank(),
                                            onClick = { save(session!!.composer.value.text) }) { Text("저장") }
                                        TextButton(enabled = !busy && draft.content.isNotEmpty(),
                                            onClick = { session?.composer?.update(ChatInput(draft.content)); close() }) { Text("불러오기") }
                                        TextButton(enabled = !busy && draft.content.isNotEmpty(), onClick = { save("") }) { Text("삭제") }
                                    }
                                    HorizontalDivider()
                                    Text("문서 · 동영상 · 오디오   최대 100MB, 14일 보관")
                                    Text("PDF, TXT, ZIP, DOCX, XLSX, PPTX, MP4, MOV, MP3, AAC, WAV, M4A", style = MaterialTheme.typography.bodySmall)
                                    Button(enabled = !busy, onClick = transfers.choose) { Text("파일 보내기") }
                                }
                                items(files) { file ->
                                    Text(file.name)
                                    Text(date(file.expiresAt) + " 만료 · " + file.size + " B", style = MaterialTheme.typography.bodySmall)
                                    TextButton(enabled = !busy, onClick = { transfers.save(file) }) { Text("저장") }
                                }
                            }
                            1 -> {
                                item {
                                    settings?.let { value ->
                                        OutlinedTextField(value.label, { if (it.length <= 80) settings = value.copy(label = it) },
                                            label = { Text("기기 이름") }, singleLine = true)
                                        Setting("메시지 알림", value.messages) { settings = value.copy(messages = it) }
                                        Setting("전화 수신 알림", value.calls) { settings = value.copy(calls = it) }
                                        Setting("같은 방에 온라인 상태 공개", value.online) { settings = value.copy(online = it) }
                                        Button(enabled = !busy, onClick = {
                                            runTask { client.register(value); settings = client.current; message = "저장했습니다." }
                                        }) { Text("설정 저장") }
                                    }
                                }
                                items(client.devices) { device ->
                                    Text(device.label + " · " + device.platform + " " + device.version)
                                    if (!device.current) TextButton(enabled = !busy, onClick = { revoke = device }) { Text("로그아웃") }
                                }
                            }
                            2 -> {
                                if (history.isEmpty()) item { Text("통화 기록이 없습니다.") }
                                items(history) { call ->
                                    val label = when (call.outcome) {
                                        "MISSED" -> "부재중"; "CANCELED" -> "발신 취소"; "REJECTED" -> "거절"
                                        "DIALING" -> "발신 중"; "ACTIVE" -> "통화 중"; "DISCONNECTED" -> "연결 끊김"
                                        "UNANSWERED" -> "응답 없음"; "INVITED" -> "수신 중"; else -> "종료"
                                    }
                                    Text(titles[call.roomId] ?: "이전 대화방", style = MaterialTheme.typography.titleSmall)
                                    Text(callMediaLabel(call.video) + (if (call.outgoing) " 발신 · " else " 수신 · ") + label)
                                    Text(date(call.startedAt) + if (call.answeredAt != null && call.endedAt != null)
                                        " · " + (call.endedAt - call.answeredAt) / 1000 + "초" else "")
                                    if (call.rttMs != null) Text("왕복 " + call.rttMs + "ms · 손실 " + ((call.lossPercent ?: 0.0) * 10).toInt()/10.0 + "%")
                                    Text("복구 " + call.recoveries + "회 · 이어받기 " + call.transfers + "회")
                                    HorizontalDivider()
                                }
                            }
                            3 -> {
                                item {
                                    Text(chatPlatform + " " + CHAT_VERSION + if (client.connected) " · 실시간 연결" else " · 재연결 중")
                                    client.release?.let { release ->
                                        Text(release.notice.ifBlank { "등록된 업데이트가 없습니다." })
                                        Text(release.notes)
                                        if (release.url.startsWith("https://")) TextButton(onClick = {
                                            runCatching { uri.openUri(release.url) }
                                        }) { Text("업데이트 열기") }
                                    }
                                    Text("오류 유형과 앱 버전만 전송합니다.")
                                }
                                items(listOf("SYNC" to "동기화","CALL" to "통화","UPLOAD" to "파일","NOTIFICATION" to "알림","LOGIN" to "로그인")) { pair ->
                                    TextButton(enabled = !busy, onClick = {
                                        runTask {
                                            api.authorizedPost("/api/chat/client/issue", mapOf("category" to pair.first, "version" to CHAT_VERSION))
                                            message = "오류를 보고했습니다."
                                        }
                                    }) { Text(pair.second + " 오류 보고") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    revoke?.let { device ->
        AlertDialog(onDismissRequest = { revoke = null }, title = { Text(device.label + "에서 로그아웃할까요?") },
            confirmButton = { TextButton(onClick = {
                revoke = null
                runTask {
                    require(roomIdentifier.matches(device.id))
                    api.authorizedRequest("/api/member/devices/" + device.id, HttpMethod.Delete)
                    client.register()
                }
            }) { Text("로그아웃") } },
            dismissButton = { TextButton(onClick = { revoke = null }) { Text("취소") } })
    }
}

@Composable private fun Setting(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, change)
    }
}
