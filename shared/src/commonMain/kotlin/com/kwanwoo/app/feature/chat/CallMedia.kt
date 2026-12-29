package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Opaque platform identifiers are only valid for the lifetime of this call.
class CallAudioDevice(val id: String, val label: String, val input: Boolean, val selected: Boolean)

internal data class Candidate(val value: String, val mid: String?, val line: Int)

internal sealed interface CallEvent {
    data object Started : CallEvent
    data object Recovering : CallEvent
    data class Received(val signal: CallSignal) : CallEvent
    data class LocalIce(val peer: String, val candidate: Candidate) : CallEvent
    data class Connection(val peer: String, val connected: Boolean) : CallEvent
    data class Failure(val message: String) : CallEvent
    data class Warning(val message: String) : CallEvent
    data class SystemMute(val muted: Boolean) : CallEvent
    data class Output(val speaker: Boolean) : CallEvent
    data class Sharing(val active: Boolean) : CallEvent
    @kotlinx.serialization.Serializable
    data class Quality(val rttMs: Int, val lossPercent: Double) : CallEvent
    data object Tick : CallEvent
}

// Only the platform adapter owns native references. Events cross threads through a single call mailbox.
internal interface CallMedia {
    // Capture failure can put a call in receive-only mode even when normal participation was requested.
    val listenOnly: Boolean
    val systemOutputOnly: Boolean get() = false
    val supportsSpeakerSwitch: Boolean get() = !systemOutputOnly
    suspend fun prepare(
        video: Boolean, incoming: Boolean, servers: List<RtcIceServer>,
        listenOnly: Boolean = false, event: (CallEvent) -> Unit,
    )
    suspend fun offer(peer: String, restart: Boolean): String
    suspend fun answer(peer: String, offer: String): String
    suspend fun receiveAnswer(peer: String, answer: String)
    // The rooftop relays one complete audio description per peer, without trickle ICE.
    fun localSdp(peer: String, completeOnly: Boolean): String? = null
    fun addCandidate(peer: String, ice: Candidate)
    fun remove(peer: String)
    fun microphone(enabled: Boolean)
    fun camera(enabled: Boolean)
    fun switchCamera()
    fun useSpeakerForVideo(): Boolean
    fun speaker(enabled: Boolean): Boolean
    fun audioDevices(): List<CallAudioDevice>
    fun selectDevice(id: String): Boolean
    @Composable fun ShareControl()
    fun stopSharing()
    fun connected() {}
    fun sampleQuality() {}
    fun close()
    @Composable fun Video(peer: String?, modifier: Modifier)
}

@Composable
internal expect fun rememberCallMedia(roomVoice: Boolean = false): CallMedia
