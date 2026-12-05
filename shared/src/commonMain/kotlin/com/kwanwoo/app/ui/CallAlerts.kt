package com.kwanwoo.app.ui

import androidx.compose.runtime.Composable
import com.kwanwoo.app.data.IncomingCall

internal interface CallAlerts {
    fun requestPermission()
    fun show(call: IncomingCall)
    fun dismiss(callId: String)
}

@Composable
internal expect fun rememberCallAlerts(): CallAlerts
