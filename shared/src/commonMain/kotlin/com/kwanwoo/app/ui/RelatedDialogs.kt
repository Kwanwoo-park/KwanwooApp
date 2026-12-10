package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.ChatSearchHit
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.LoginDevice
import com.kwanwoo.app.data.TodoSource
import com.kwanwoo.app.data.createTodo
import com.kwanwoo.app.data.loginDevices
import com.kwanwoo.app.data.pushOption
import com.kwanwoo.app.data.revokeDevice
import com.kwanwoo.app.data.searchChat
import kotlinx.coroutines.launch

@Composable
internal fun ChatSearchDialog(
    api: KwanwooApi,
    roomId: String,
    onUnauthorized: () -> Unit,
    onClose: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ChatSearchHit>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("채팅방 검색") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                PushOptionSwitch(api, "/api/mobile/push/rooms/$roomId/mute", "이 채팅방 푸시 음소거", onUnauthorized)
                OutlinedTextField(query, { query = it.take(80) }, singleLine = true, label = { Text("검색어") })
                OutlinedTextField(from, { from = it.take(10) }, singleLine = true, label = { Text("시작일 YYYY-MM-DD") })
                OutlinedTextField(to, { to = it.take(10) }, singleLine = true, label = { Text("종료일 YYYY-MM-DD") })
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (results?.isEmpty() == true) Text("검색 결과가 없습니다")
                results.orEmpty().forEach { hit ->
                    TextButton(onClick = { onOpen(hit.id) }) { Text(hit.sentAt.replace('T', ' ').take(16) + " · " + hit.text) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && query.isNotBlank(), onClick = {
                scope.launch {
                    busy = true
                    error = null
                    results = null
                    try {
                        results = api.searchChat(roomId, query, from.trim(), to.trim())
                    } catch (exception: Exception) {
                        error = if (exception is ApiException && exception.statusCode == 404) "이 채팅방에서는 대화 검색을 사용할 수 없습니다."
                        else exception.requestError("채팅을 검색하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "검색 중" else "검색") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}

@Composable
internal fun TaskFromSourceDialog(api: KwanwooApi, source: TodoSource, onUnauthorized: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember(source) { mutableStateOf("") }
    var date by remember(source) { mutableStateOf<String?>(null) }
    var pickingDate by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("할 일로 저장") },
        text = {
            Column {
                OutlinedTextField(title, { title = it.take(255) }, enabled = !busy, label = { Text("할 일") })
                TextButton(enabled = !busy, onClick = { pickingDate = true }) { Text(date ?: "마감일 선택") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && title.isNotBlank(), onClick = {
                scope.launch {
                    busy = true
                    try {
                        api.createTodo(title, date, source)
                        onClose()
                    } catch (exception: Exception) {
                        error = exception.requestError("할 일을 저장하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text("저장") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("취소") } },
    )
    if (pickingDate) TodoDatePicker(date, false, null, onDismiss = { pickingDate = false }) {
        date = it
        pickingDate = false
    }
}

@Composable
internal fun DeviceSessionsDialog(api: KwanwooApi, onUnauthorized: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<LoginDevice>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<LoginDevice?>(null) }
    var busy by remember { mutableStateOf(false) }

    suspend fun load() {
        try {
            devices = api.loginDevices()
        } catch (exception: Exception) {
            error = if (exception is ApiException && exception.statusCode == 404) "현재 서버에서는 로그인 기기 관리를 사용할 수 없습니다."
            else exception.requestError("로그인 기기를 불러오지 못했습니다", onUnauthorized)
        }
    }

    LaunchedEffect(api) { load() }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("내 로그인 기기") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (devices != null) {
                    PushOptionSwitch(api, "/api/mobile/push/preview", "잠금화면 알림 내용 표시", onUnauthorized)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (devices?.isEmpty() == true) Text("다시 로그인하면 이 기기가 목록에 표시됩니다.")
                devices.orEmpty().forEach { device ->
                    val label = if (device.client == "MOBILE") "모바일 앱" else "웹 브라우저"
                    Text(listOfNotNull(label, "이 기기".takeIf { device.current }, device.ipAddress,
                        device.lastSeenAt?.replace('T', ' ')?.take(16)).joinToString(" · "))
                    TextButton(enabled = !busy, onClick = { selected = device }) { Text("로그아웃") }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onClose) { Text("닫기") } },
    )
    selected?.let { device ->
        AlertDialog(
            onDismissRequest = { if (!busy) selected = null },
            title = { Text("이 기기를 로그아웃할까요?") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            api.revokeDevice(device.id)
                            selected = null
                            if (device.current) {
                                onClose()
                                onUnauthorized()
                            } else {
                                load()
                            }
                        } catch (exception: Exception) {
                            selected = null
                            error = exception.requestError("기기 로그아웃에 실패했습니다", onUnauthorized)
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("로그아웃") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { selected = null }) { Text("취소") } },
        )
    }
}

@Composable
internal fun PushOptionSwitch(api: KwanwooApi, path: String, label: String, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var enabled by remember(path) { mutableStateOf<Boolean?>(null) }
    var busy by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var unavailable by remember(path) { mutableStateOf(false) }

    suspend fun update(value: Boolean?) {
        busy = true
        error = null
        try {
            enabled = api.pushOption(path, value)
        } catch (exception: Exception) {
            if (exception is ApiException && exception.statusCode == 404) {
                unavailable = true
            } else {
                error = exception.requestError("푸시 알림 설정을 확인하지 못했습니다", onUnauthorized)
            }
        } finally {
            busy = false
        }
    }

    LaunchedEffect(api, path) { update(null) }
    if (!unavailable) {
        enabled?.let { value ->
            PreferenceSwitch(label, value, !busy) { next -> scope.launch { update(next) } }
        }
        FeatureError(error) { if (!busy) scope.launch { update(null) } }
    }
}
