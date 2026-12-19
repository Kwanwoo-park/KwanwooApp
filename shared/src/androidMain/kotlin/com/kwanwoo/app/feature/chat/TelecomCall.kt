package com.kwanwoo.app.feature.chat

import android.content.Context
import android.net.Uri
import android.telecom.DisconnectCause
import androidx.annotation.RequiresApi
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallsManager
import kotlinx.coroutines.*

/** Telecom owns audio focus and routing for registered calls. Pre-O devices use CallAudio. */
@RequiresApi(26)
internal class TelecomCall(
    private val context: Context,
    private val video: Boolean,
    private val incoming: Boolean,
    private val hangup: () -> Unit,
    private val onMute: (Boolean) -> Unit,
    private val event: (CallEvent) -> Unit,
) {
    private val handleFailure = CoroutineExceptionHandler { _, _ ->
        if (!closed && !registered.complete(false)) {
            event(CallEvent.Warning("시스템 통화 제어를 사용할 수 없습니다."))
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + handleFailure)
    private val registered = CompletableDeferred<Boolean>()
    private var control: CallControlScope? = null
    private var current: CallEndpointCompat? = null
    private var endpoints = emptyList<CallEndpointCompat>()
    private var closed = false
    private var remoteEnd = false

    suspend fun start(): Boolean {
        scope.launch {
            try {
                val manager = CallsManager(context)
                manager.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE or CallsManager.CAPABILITY_SUPPORTS_VIDEO_CALLING)
                val type = if (video) CallAttributesCompat.CALL_TYPE_VIDEO_CALL else CallAttributesCompat.CALL_TYPE_AUDIO_CALL
                val attributes = CallAttributesCompat(
                    callMediaLabel(video), Uri.fromParts("sip", "call@kwanwoo.invalid", null),
                    if (incoming) CallAttributesCompat.DIRECTION_INCOMING else CallAttributesCompat.DIRECTION_OUTGOING,
                    type, 0,
                )
                manager.addCall(attributes, onAnswer = {}, onDisconnect = {
                    withContext(Dispatchers.Main.immediate) {
                        remoteEnd = true
                        if (!closed) hangup()
                    }
                }, onSetActive = {}, onSetInactive = {}) {
                    val call = this
                    control = call
                    if (closed) {
                        scope.launch { call.disconnect(DisconnectCause(DisconnectCause.CANCELED)) }
                    } else {
                        scope.launch answer@{
                            if (incoming && call.answer(type) is CallControlResult.Error) {
                                registered.complete(false)
                                return@answer
                            }
                            registered.complete(true)
                        }
                        scope.launch { call.availableEndpoints.collect { endpoints = it } }
                        scope.launch {
                            call.currentCallEndpoint.collect {
                                current = it
                                event(CallEvent.Output(it.type == CallEndpointCompat.TYPE_SPEAKER))
                            }
                        }
                        scope.launch { call.isMuted.collect { onMute(it) } }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (control != null && !closed) event(CallEvent.Failure("시스템에서 통화를 종료했습니다."))
            } finally {
                registered.complete(false)
            }
        }
        return withTimeoutOrNull(6500) { registered.await() } == true
    }

    fun connected() {
        if (!incoming) scope.launch {
            if (control?.setActive() is CallControlResult.Error) {
                event(CallEvent.Warning("시스템 통화 상태를 갱신하지 못했습니다."))
            }
        }
    }

    fun outputs() = endpoints.map { route ->
        val label = when (route.type) {
            CallEndpointCompat.TYPE_EARPIECE -> "수화기"
            CallEndpointCompat.TYPE_SPEAKER -> "스피커"
            CallEndpointCompat.TYPE_WIRED_HEADSET -> "유선 이어폰"
            CallEndpointCompat.TYPE_BLUETOOTH -> "블루투스 · ${route.name}"
            else -> route.name.toString()
        }
        CallAudioDevice(route.identifier.toString(), label, false, current?.identifier == route.identifier)
    }

    fun output(id: String) = change(endpoints.firstOrNull { it.identifier.toString() == id })

    fun speaker(enabled: Boolean): Boolean {
        val selected = if (enabled) endpoints.firstOrNull { it.type == CallEndpointCompat.TYPE_SPEAKER }
        else endpoints.firstOrNull { it.type == CallEndpointCompat.TYPE_BLUETOOTH || it.type == CallEndpointCompat.TYPE_WIRED_HEADSET }
            ?: endpoints.firstOrNull { it.type == CallEndpointCompat.TYPE_EARPIECE }
        return change(selected)
    }

    private fun change(selected: CallEndpointCompat?): Boolean {
        val call = control ?: return false
        if (selected == null || closed) return false
        scope.launch {
            if (call.requestEndpointChange(selected) is CallControlResult.Error) {
                event(CallEvent.Output(current?.type == CallEndpointCompat.TYPE_SPEAKER))
                event(CallEvent.Warning("오디오 출력 장치를 변경하지 못했습니다."))
            }
        }
        return true
    }

    fun close() {
        if (closed) return
        closed = true
        scope.launch {
            try {
                if (!remoteEnd) withTimeoutOrNull(2500) {
                    control?.disconnect(DisconnectCause(DisconnectCause.LOCAL))
                }
            } finally {
                scope.cancel()
            }
        }
    }
}
