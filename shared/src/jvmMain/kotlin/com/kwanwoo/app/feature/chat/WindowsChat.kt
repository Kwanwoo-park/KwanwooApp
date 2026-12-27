package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.kwanwoo.app.LocalWindowsFrame
import java.awt.Taskbar
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import javax.swing.JOptionPane

internal actual val chatPlatform = "WINDOWS"
internal actual val chatOS: String = System.getProperty("os.name")

@Composable
internal actual fun ApplyChatBadge(count: Int?) {
    val frame = LocalWindowsFrame.current
    LaunchedEffect(count) {
        frame.title = if (count != null && count > 0) "($count) Kwanwoo APP" else "Kwanwoo APP"
    }
}

@Composable
internal actual fun rememberShareLink(): (String) -> Unit {
    val frame = LocalWindowsFrame.current
    return remember(frame) {
        { link ->
            val copied = runCatching {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(link), null)
            }.isSuccess
            JOptionPane.showMessageDialog(frame, if (copied) "채팅방 초대 링크를 복사했습니다." else "클립보드를 열지 못했습니다.")
        }
    }
}

@Composable
internal actual fun rememberCallAlerts(): CallAlerts {
    val frame = LocalWindowsFrame.current
    return remember(frame) {
        object : CallAlerts {
            private var ringing: String? = null
            override fun requestPermission() = Unit // The taskbar needs no notification permission.
            override fun show(call: IncomingCall) {
                if (ringing == call.callId) return
                ringing = call.callId
                Toolkit.getDefaultToolkit().beep()
                runCatching { Taskbar.getTaskbar().requestWindowUserAttention(frame) }
            }
            override fun dismiss(callId: String) {
                if (ringing == callId) ringing = null
            }
        }
    }
}
