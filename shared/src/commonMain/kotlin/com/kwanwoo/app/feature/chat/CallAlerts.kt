package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable

internal interface CallAlerts {
    fun requestPermission()
    fun show(call: IncomingCall)
    fun dismiss(callId: String)
}

@Composable
internal expect fun rememberCallAlerts(): CallAlerts
