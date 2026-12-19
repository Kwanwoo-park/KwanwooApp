package com.kwanwoo.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.ui.model.Screen
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class Shortcut(val id: String) {
    MEMO("memo"), TODO("todo"), WRITE("write"), CHATS("chats")
}

internal val quickLink = MutableStateFlow<Shortcut?>(null)

fun openShortcut(action: String) {
    Shortcut.entries.find { it.id == action }?.let { quickLink.value = it }
}

internal var deviceInfo = ""
    private set
private var deviceLock by mutableStateOf(DeviceLock())

fun configureDevice(info: String, saved: String, authenticate: (UnlockRequest) -> Unit, save: (String) -> Unit) {
    deviceInfo = info
    deviceLock.reset()
    deviceLock = DeviceLock(saved, authenticate, save)
}

fun backgroundLock() = deviceLock.reset()

fun releaseDevice() {
    deviceLock.reset()
    deviceLock = DeviceLock(deviceLock.mode.name)
}

internal fun AppState.requiresUnlock() = loggedIn && !deviceLock.unlocked &&
    needsLock(deviceLock.mode, navigation.screen, features.lastOrNull())

@Composable
internal fun AppState.PrivacyGate(foreground: Boolean, content: @Composable () -> Unit) {
    val lock = deviceLock
    val protect = loggedIn && needsLock(lock.mode, navigation.screen, features.lastOrNull())
    LaunchedEffect(lock, protect, foreground, loggedIn) {
        if (!foreground || !protect) lock.reset()
    }
    if (requiresUnlock()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("화면이 잠겼습니다", style = MaterialTheme.typography.headlineSmall)
            if (lock.failed) Text("인증을 완료하지 못했습니다. 기기의 생체 인증 설정을 확인해 주세요.")
            Button(onClick = { lock.request() }, enabled = foreground && !lock.busy) { Text("잠금 해제") }
            if (lock.mode != LockMode.ALL) TextButton(onClick = { navigation.openScreen(Screen.Feed) }) { Text("홈으로") }
            TextButton(onClick = ::logout) { Text("로그아웃") }
        }
    } else content()
}

@Composable
internal fun DeviceLockSettings(onBack: () -> Unit) {
    val lock = deviceLock
    FeaturePage("앱 잠금", onBack) {
        FeatureForm {
            Text("이 기기에서 생체 인증을 사용합니다. 선택한 화면은 다시 열거나 백그라운드에서 돌아오면 잠깁니다.")
            Text("메모 보호에는 내 기기 보관함, 일정과 보관함, 내 작업실과 서비스 관리 화면도 포함됩니다.", style = MaterialTheme.typography.bodySmall)
            for (choice in LockMode.entries) {
                FilterChip(
                    selected = lock.mode == choice,
                    onClick = { if (choice != lock.mode) lock.request(choice) },
                    label = { Text(choice.label) },
                    enabled = !lock.busy,
                )
            }
            if (lock.failed) Text("인증을 완료하지 못했습니다. 등록된 얼굴이나 지문을 확인해 주세요.")
            Text(deviceInfo, style = MaterialTheme.typography.bodySmall)
        }
    }
}
