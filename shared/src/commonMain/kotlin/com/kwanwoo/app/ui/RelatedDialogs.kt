package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.PreferenceSwitch
import com.kwanwoo.app.feature.auth.LoginDevice
import com.kwanwoo.app.feature.auth.loginDevices
import com.kwanwoo.app.feature.auth.revokeDevice
import com.kwanwoo.app.feature.notification.pushOption
import com.kwanwoo.app.feature.todo.TodoEditorDialog
import com.kwanwoo.app.feature.todo.TodoSource
import com.kwanwoo.app.feature.todo.createTodo
import kotlinx.coroutines.launch

@Composable
internal fun LinkedTaskDialog(api: KwanwooApi, source: TodoSource, onUnauthorized: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    TodoEditorDialog(api, null, busy, error, onUnauthorized, onDismiss = { if (!busy) onClose() }, title = "할 일로 저장") { title, dates, frequency ->
        scope.launch {
            busy = true
            try {
                api.createTodo(title, dates.due, source, frequency, dates.start)
                onClose()
            } catch (exception: Exception) {
                error = exception.requestError("할 일을 저장하지 못했습니다", onUnauthorized)
            } finally {
                busy = false
            }
        }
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
                    PushOptionSwitch(api, null, "잠금화면 알림 내용 표시", onUnauthorized)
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
internal fun PushOptionSwitch(api: KwanwooApi, roomId: String?, label: String, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var enabled by remember(roomId) { mutableStateOf<Boolean?>(null) }
    var busy by remember(roomId) { mutableStateOf(false) }
    var error by remember(roomId) { mutableStateOf<String?>(null) }
    var unavailable by remember(roomId) { mutableStateOf(false) }

    suspend fun update(value: Boolean?) {
        if (busy) return
        busy = true
        error = null
        try {
            enabled = api.pushOption(roomId, value)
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

    LaunchedEffect(api, roomId) { update(null) }
    if (!unavailable) {
        PreferenceSwitch(label, enabled, !busy) { next -> scope.launch { update(next) } }
        FeatureError(error) { if (!busy) scope.launch { update(null) } }
    }
}
