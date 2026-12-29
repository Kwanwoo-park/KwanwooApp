package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.kwanwoo.app.core.network.ApiException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.UIKit.UIView
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// SwiftPM links WebRTC into the iOS app. Keep the SDK types out of the shared framework and extensions.
interface IosRtcFactory {
    fun create(): IosRtcEngine
}

fun interface IosRtcCompletion {
    fun finish(value: String?, error: String?)
}

interface IosRtcEvents {
    fun ice(peer: String, candidate: String, mid: String?, line: Int)
    fun connection(peer: String, connected: Boolean)
    fun problem(message: String, fatal: Boolean)
    fun mute(muted: Boolean)
    fun output(speaker: Boolean)
    fun sharing(active: Boolean)
    fun quality(rttMs: Int, loss: Double)
}

interface IosRtcEngine {
    val listenOnly: Boolean
    fun localSdp(peer: String, completeOnly: Boolean): String?
    fun prepare(video: Boolean, incoming: Boolean, roomVoice: Boolean, listenOnly: Boolean, servers: List<RtcIceServer>, events: IosRtcEvents, completion: IosRtcCompletion)
    fun offer(peer: String, restart: Boolean, completion: IosRtcCompletion)
    fun answer(peer: String, offer: String, completion: IosRtcCompletion)
    fun receiveAnswer(peer: String, answer: String, completion: IosRtcCompletion)
    fun addCandidate(peer: String, candidate: String, mid: String?, line: Int)
    fun remove(peer: String)
    fun microphone(enabled: Boolean)
    fun camera(enabled: Boolean)
    fun switchCamera()
    fun useSpeakerForVideo(): Boolean
    fun speaker(enabled: Boolean): Boolean
    fun audioDevices(): List<CallAudioDevice>
    fun selectDevice(id: String): Boolean
    fun sharingPicker(): UIView?
    fun cancelPicker()
    fun stopSharing()
    fun renderer(peer: String?): UIView
    fun detach(view: UIView)
    fun connected()
    fun sampleQuality()
    fun close()
}

internal val LocalRtcFactory = staticCompositionLocalOf<IosRtcFactory> { error("Missing WebRTC factory") }

@Composable
internal actual fun rememberCallMedia(roomVoice: Boolean): CallMedia {
    val factory = LocalRtcFactory.current
    return remember(factory, roomVoice) { IosCallMedia(factory.create(), roomVoice) }
}

private class IosCallMedia(private val engine: IosRtcEngine, private val roomVoice: Boolean) : CallMedia {
    private suspend fun request(start: (IosRtcCompletion) -> Unit): String =
        suspendCancellableCoroutine { continuation ->
            start(IosRtcCompletion { value, error ->
                if (continuation.isActive) {
                    if (error == null) continuation.resume(value.orEmpty())
                    else continuation.resumeWithException(ApiException(error))
                }
            })
        }

    override val listenOnly get() = engine.listenOnly
    override val systemOutputOnly get() = listenOnly

    override suspend fun prepare(
        video: Boolean, incoming: Boolean, servers: List<RtcIceServer>, listenOnly: Boolean, event: (CallEvent) -> Unit,
    ) {
        val callbacks = object : IosRtcEvents {
            override fun ice(peer: String, candidate: String, mid: String?, line: Int) =
                event(CallEvent.LocalIce(peer, Candidate(candidate, mid, line)))
            override fun connection(peer: String, connected: Boolean) = event(CallEvent.Connection(peer, connected))
            override fun mute(muted: Boolean) = event(CallEvent.SystemMute(muted))
            override fun output(speaker: Boolean) = event(CallEvent.Output(speaker))
            override fun quality(rttMs: Int, loss: Double) = event(CallEvent.Quality(rttMs, loss))
            override fun sharing(active: Boolean) = event(CallEvent.Sharing(active))
            override fun problem(message: String, fatal: Boolean) =
                event(if (fatal) CallEvent.Failure(message) else CallEvent.Warning(message))
        }
        request { engine.prepare(video, incoming, roomVoice, listenOnly, servers, callbacks, it) }
    }

    override fun localSdp(peer: String, completeOnly: Boolean) = engine.localSdp(peer, completeOnly)
    override suspend fun offer(peer: String, restart: Boolean) = request { engine.offer(peer, restart, it) }
    override suspend fun answer(peer: String, offer: String) = request { engine.answer(peer, offer, it) }
    override suspend fun receiveAnswer(peer: String, answer: String) {
        request { engine.receiveAnswer(peer, answer, it) }
    }
    override fun addCandidate(peer: String, ice: Candidate) = engine.addCandidate(peer, ice.value, ice.mid, ice.line)
    override fun remove(peer: String) = engine.remove(peer)
    override fun microphone(enabled: Boolean) = engine.microphone(enabled)
    override fun camera(enabled: Boolean) = engine.camera(enabled)
    override fun switchCamera() = engine.switchCamera()
    override fun useSpeakerForVideo() = engine.useSpeakerForVideo()
    override fun speaker(enabled: Boolean) = engine.speaker(enabled)
    override fun audioDevices() = engine.audioDevices()
    override fun selectDevice(id: String) = engine.selectDevice(id)
    override fun stopSharing() = engine.stopSharing()

    @OptIn(ExperimentalForeignApi::class)
    @Composable
    override fun ShareControl() {
        var open by remember { mutableStateOf(false) }
        TextButton(onClick = { open = true }) { Text("화면 공유", color = Color(0xFFB9E6DA)) }
        if (!open) return
        val picker = remember(engine) { engine.sharingPicker() }
        DisposableEffect(engine) { onDispose { engine.cancelPicker() } }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("화면 공유") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (picker == null) Text("화면 공유를 시작할 수 없습니다. 앱 그룹 설정을 확인해 주세요.")
                    else {
                        Text("아래 방송 버튼을 눌러 시작하세요. 알림과 다른 앱을 포함한 전체 화면이 통화 참여자에게 보입니다.")
                        UIKitView(factory = { picker }, modifier = Modifier.size(64.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("닫기") } },
        )
    }

    override fun connected() = engine.connected()
    override fun sampleQuality() = engine.sampleQuality()
    override fun close() = engine.close()

    @OptIn(ExperimentalForeignApi::class)
    @Composable
    override fun Video(peer: String?, modifier: Modifier) {
        UIKitView(factory = { engine.renderer(peer) }, modifier = modifier, onRelease = engine::detach)
    }
}
