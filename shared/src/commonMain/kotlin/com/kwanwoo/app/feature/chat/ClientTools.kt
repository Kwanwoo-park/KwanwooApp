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
import com.kwanwoo.app.core.time.koreanTime
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.core.network.ApiException
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

// Keep the collector mounted while participants, photos or polls replace the message list.
@Composable
internal fun rememberRoomUpdates(api: KwanwooApi, session: ChatSession): String {
    val client = api.chatClient
    val composer = session.composer
    var hint by remember(session) { mutableStateOf("") }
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
    return hint
}

@Composable
internal fun ClientTools(
    api: KwanwooApi, session: ChatSession? = null, join: (VoiceCall) -> Unit = {}, showTools: Boolean = true,
    hint: String = "", foreground: Boolean = true,
) {
    val client = api.chatClient
    if (!client.available) return
    var open by remember(session) { mutableStateOf(false) }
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
        if (!showTools) return
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { open = true }) { Text("파일 · 초안 · 통화") }
            Text(hint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    } else {
        TextButton(onClick = { open = true }) {
            Text(if (client.release?.notice.isNullOrBlank()) "내 기기" else "내 기기 •")
        }
    }
    if (open) ClientDialog(api, session, { open = false }, join, foreground)
}

private fun date(ms: Long) = koreanTime(ms) + " KST"

@Composable
private fun ClientDialog(api: KwanwooApi, session: ChatSession?, close: () -> Unit, join: (VoiceCall) -> Unit, foreground: Boolean) {
    val room = session?.composer?.roomId
    val path = "/api/chat/rooms/" + room
    val client = api.chatClient
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var settings by remember { mutableStateOf(client.current) }
    var entries by remember { mutableStateOf(emptyList<ActiveCall>()) }
    var titles by remember { mutableStateOf(emptyMap<String, String>()) }
    var roomOnly by remember(room) { mutableStateOf(room != null) }
    var retryUpload by remember(room) { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var history by remember { mutableStateOf(emptyList<CloudCall>()) }
    var files by remember { mutableStateOf(emptyList<RoomFile>()) }
    var draft by remember { mutableStateOf(CloudDraft("", 0)) }
    var online by remember { mutableStateOf(emptyList<String>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(if (session == null) 1 else 0) }
    var confirmation by remember(room) { mutableStateOf<Pair<String, () -> Unit>?>(null) }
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

    suspend fun loadHistory(currentRoom: Boolean) {
        val query = if (currentRoom && room != null) mapOf("roomId" to room) else emptyMap()
        history = api.authorizedGet("/api/chat/client/calls", query).body()
        roomOnly = currentRoom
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
        loadHistory(roomOnly)
        client.release = api.authorizedGet("/api/chat/client/release").body()
    }

    fun save(value: String) = runTask {
        draft = api.authorizedRequest(path + "/draft", HttpMethod.Put) {
            setBody(CloudDraft(value, draft.revision))
        }.body()
        message = "초안을 반영했습니다."
    }

    fun saveDraft(text: String) {
        if (draft.content == text) return
        if (draft.content.isEmpty()) return save(text)
        val question = if (text.isEmpty()) "서버 초안을 삭제할까요?" else "기존 서버 초안을 덮어쓸까요?"
        confirmation = question to { save(text) }
    }

    fun loadDraft() {
        val composer = session?.composer ?: return
        val input = composer.value
        if (input.text == draft.content) return close()
        val replaceText = {
            if (composer.value == input) {
                composer.update(input.copy(text = draft.content))
                close()
            } else {
                message = "입력이 바뀌었습니다. 확인 후 다시 불러오세요."
            }
        }
        if (input.text.isEmpty()) replaceText()
        else confirmation = "작성 중인 글을 서버 초안으로 교체할까요? 답장 대상은 유지됩니다." to replaceText
    }

    val transfers = rememberTransfers({ name, size, source ->
        busy = true
        try {
            message = "전송 준비 중"
            val sent = api.sendRoomFile(requireNotNull(room), name, size, source, retry = {
                val answer = CompletableDeferred<Boolean>()
                retryUpload = answer
                try { answer.await() } finally { retryUpload = null }
            }) { message = "전송 " + (it * 100 / size) + "%" }
            if (sent) {
                files = api.authorizedGet(path + "/files").body()
                message = "전송했습니다."
            } else message = "파일 전송을 취소했습니다."
        } finally { busy = false }
    }, { file, sink ->
        busy = true
        try {
            api.downloadRoomFile(requireNotNull(room), file, sink) { message = "저장 " + (it * 100 / file.size) + "%" }
            message = "파일을 받았습니다."
        } finally { busy = false }
    }, { message = it })

    LaunchedEffect(room) { reload() }
    LaunchedEffect(room, tab, foreground) {
        if (room == null || tab != 0 || !foreground) return@LaunchedEffect
        while (isActive) {
            if (!busy) {
                try { online = api.authorizedGet(path + "/online").body() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { online = emptyList() }
            }
            delay(30_000)
        }
    }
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
                                    fun enter(listenOnly: Boolean) {
                                        val action = if (call.takeover) "TAKEOVER" else "JOIN"
                                        val request = VoiceCall(requireNotNull(room), call.id, call.video, action, listenOnly)
                                        val proceed = { close(); join(request) }
                                        if (call.takeover) {
                                            val mode = if (listenOnly) "듣기만 모드로 " else ""
                                            confirmation = "다른 기기에서 통화를 종료하고 이 기기에서 ${mode}이어받을까요?" to proceed
                                        } else proceed()
                                    }
                                    Row {
                                        Button(enabled = !busy, onClick = { enter(false) }) {
                                            Text(if (call.takeover) "이 기기로 이어받기" else "진행 중인 통화 참여")
                                        }
                                        TextButton(enabled = !busy, onClick = { enter(true) }) { Text("듣기만") }
                                    }
                                }
                                item {
                                    Text("서버 초안 · 직접 저장한 텍스트만 30일 보관")
                                    Text(draft.content.ifBlank { "저장된 초안 없음" }, maxLines = 3)
                                    Row {
                                        TextButton(enabled = !busy && !session?.composer?.value?.text.isNullOrBlank(),
                                            onClick = { saveDraft(session!!.composer.value.text) }) { Text("저장") }
                                        TextButton(enabled = !busy && draft.content.isNotEmpty(),
                                            onClick = { loadDraft() }) { Text("불러오기") }
                                        TextButton(enabled = !busy && draft.content.isNotEmpty(), onClick = { saveDraft("") }) { Text("삭제") }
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
                                if (room != null) item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(roomOnly, { runTask { loadHistory(true) } }, { Text("이 채팅방") }, enabled = !busy)
                                        FilterChip(!roomOnly, { runTask { loadHistory(false) } }, { Text("전체") }, enabled = !busy)
                                    }
                                }
                                if (history.isEmpty()) item { Text("통화 기록이 없습니다.") }
                                items(history) { call ->
                                    val label = callOutcomeLabel(call.outcome)
                                    Text(titles[call.roomId] ?: "이전 대화방", style = MaterialTheme.typography.titleSmall)
                                    Text(callMediaLabel(call.video) + (if (call.outgoing) " 발신 · " else " 수신 · ") + label)
                                    Text(date(call.startedAt) + if (call.answeredAt != null && call.endedAt != null)
                                        " · " + (call.endedAt - call.answeredAt) / 1000 + "초" else "")
                                    callQualityLabel(call.rttMs?.toDouble(), call.lossPercent)?.let { Text(it) }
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
                                items(chatIssueLabels.toList()) { pair ->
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
    retryUpload?.let { answer ->
        AlertDialog(onDismissRequest = { answer.complete(false) },
            title = { Text("파일 전송이 중단됐습니다") },
            text = { Text("연결을 확인하고 마지막으로 전송된 위치부터 이어서 보낼까요?") },
            confirmButton = { TextButton(onClick = { answer.complete(true) }) { Text("이어서 보내기") } },
            dismissButton = { TextButton(onClick = { answer.complete(false) }) { Text("취소") } })
    }
    confirmation?.let { (question, apply) ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(question) },
            confirmButton = { TextButton(enabled = !busy, onClick = { confirmation = null; apply() }) { Text("확인") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("취소") } })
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
