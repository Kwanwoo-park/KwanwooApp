package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

private const val PEER_CONNECTION_FAILED = "참여자와 연결하지 못했습니다."

// Keep native media alive across signaling reconnects. Serialize callbacks and network events on Main.
internal class CallSession(
    val start: CallSignal, val media: CallMedia, private val requestedListenOnly: Boolean = false,
) {
    val listenOnly get() = requestedListenOnly || media.listenOnly
    val video = start.video == true
    var title by mutableStateOf(callMediaLabel(video))
        private set
    var ready by mutableStateOf(false)
        private set
    var ended by mutableStateOf<String?>(null)
        private set
    var warning by mutableStateOf<String?>(null)
        private set
    var micOn by mutableStateOf(true)
        private set
    var cameraOn by mutableStateOf(video)
        private set
    var sharing by mutableStateOf(false)
        private set
    var loudspeaker by mutableStateOf(false)
        private set
    private val incoming = start.type == "ACCEPT"
    private var started by mutableStateOf(false)
    private var seconds by mutableIntStateOf(0)
    private var privacyLocked = false
    private var selfEmail: String? = null
    private var reconnectingSince by mutableStateOf<Int?>(null)
    private val events = Channel<CallEvent>(Channel.UNLIMITED)
    internal val outgoing = Channel<CallSignal>(Channel.UNLIMITED)
    private val participants = CallParticipants(start, media, outgoing) { ended = PEER_CONNECTION_FAILED }
    val peers get() = participants.peers

    val status: String get() {
        val elapsed = participants.connectedAt?.let { seconds - it }
        return when {
            ended != null -> ended.orEmpty()
            !ready -> "통화 준비 중"
            !started -> "서버에 연결 중"
            reconnectingSince != null -> "통화 서버에 다시 연결 중"
            peers.values.any { it.state == PeerState.CONNECTED } ->
                "통화 중  " + (elapsed ?: 0).let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" }
            peers.values.any { it.state == PeerState.RECOVERING } -> "다시 연결 중"
            participants.joined || incoming -> "참여자 연결 중"
            else -> "상대방 응답 대기 중"
        }
    }

    suspend fun run(api: KwanwooApi, onUnauthorized: () -> Unit) = coroutineScope {
        try {
            prepare(api)
            processEvents(api, onUnauthorized)
        } catch (e: Exception) {
            ended = e.requestError("통화를 시작하지 못했습니다. 연결 상태를 확인해 주세요.", onUnauthorized)
        } finally {
            // Release media immediately. The signaling job can still be flushing HANGUP.
            ready = false
            sharing = false
            events.close()
            outgoing.close()
            media.close()
        }
    }

    private suspend fun prepare(api: KwanwooApi) {
        mediaEvents = api.chatClient.available
        val details = api.loadRoomDetails(start.roomId)
        if (details.participants.size < 2) throw ApiException("채팅방에 두 명 이상 있어야 통화할 수 있습니다.")
        selfEmail = details.participants.firstOrNull { it.me }?.email
        details.name.takeIf { it.isNotBlank() }?.let { title = it }
        val servers = api.callIceServers()
        try {
            media.prepare(video, incoming, servers, requestedListenOnly) { events.trySend(it) }
        } catch (e: Exception) {
            if (e !is CancellationException && incoming) {
                withTimeoutOrNull(2_000) { runCatching { api.rejectIncomingCall(start.callId) } }
            }
            throw e
        }
        micOn = !listenOnly
        cameraOn = video && !listenOnly
        ready = true
        if (privacyLocked && cameraOn) media.camera(false)
        if (video && media.supportsSpeakerSwitch && media.useSpeakerForVideo()) loudspeaker = media.speaker(true)
    }

    private suspend fun CoroutineScope.processEvents(api: KwanwooApi, onUnauthorized: () -> Unit) {
        val socket = launch {
            try {
                api.signalCall(start, events, outgoing) { participants.connectedAt != null && ended == null }
            } catch (e: Exception) {
                events.trySend(CallEvent.Failure(e.requestError("통화 서버 연결이 끊어졌습니다.", onUnauthorized)))
            }
        }
        val timer = launch {
            while (isActive) {
                delay(1_000)
                events.send(CallEvent.Tick)
            }
        }
        try {
            while (ended == null) {
                ensureActive()
                handle(events.receive())
            }
        } finally {
            socket.cancel()
            timer.cancel()
        }
    }

    fun toggleMic() {
        if (!ready || listenOnly) return
        micOn = !micOn
        media.microphone(micOn)
    }

    // App authentication can remain locked after the OS has already unlocked the device.
    // Don't overwrite a user's explicit camera-off choice while hiding the call.
    fun privacyChanged(locked: Boolean) {
        if (privacyLocked == locked) return
        privacyLocked = locked
        if (ready && cameraOn) media.camera(!locked)
        if (ready && video && locked) media.stopSharing()
    }

    fun toggleCamera() {
        if (!ready || listenOnly || privacyLocked || !video || sharing) return
        cameraOn = !cameraOn
        media.camera(cameraOn)
    }

    fun selectDevice(id: String) {
        if (!ready || privacyLocked) return
        warning = if (media.selectDevice(id)) null else "장치를 변경하지 못했습니다. 연결 상태를 확인해 주세요."
    }

    fun toggleSpeaker() {
        if (!ready || !media.supportsSpeakerSwitch) return
        if (media.speaker(!loudspeaker)) {
            loudspeaker = !loudspeaker
            warning = null
        } else warning = "오디오 출력 장치를 변경하지 못했습니다."
    }

    internal suspend fun handle(event: CallEvent) {
        if (ended != null) return
        when (event) {
            CallEvent.Started -> {
                started = true
                seconds = 0
            }
            CallEvent.Recovering -> reconnectingSince = seconds
            is CallEvent.Received -> receive(event.signal)
            is CallEvent.Failure -> ended = event.message
            is CallEvent.Warning -> warning = event.message
            is CallEvent.SystemMute -> {
                micOn = !listenOnly && !event.muted
                if (listenOnly) cameraOn = false
            }
            is CallEvent.Output -> loudspeaker = event.speaker
            is CallEvent.Sharing -> {
                if (event.active && (listenOnly || privacyLocked || !video)) media.stopSharing()
                else sharing = event.active
            }
            is CallEvent.LocalIce -> participants.localIce(event)
            is CallEvent.Connection -> participants.connection(event, seconds, reconnectingSince == null)
            is CallEvent.Quality -> if (event.rttMs in 0..60_000 && event.lossPercent in 0.0..100.0) {
                quality = event
            }
            CallEvent.Tick -> tick()
        }
    }

    var quality by mutableStateOf<CallEvent.Quality?>(null)
        private set
    private var mediaEvents = false
    private var lastMedia = ""
    private fun tick() {
        seconds++
        if (!started) {
            if (seconds >= 30) ended = "통화 서버에 연결하지 못했습니다."
            return
        }
        reconnectingSince?.let {
            if (seconds - it >= 10) ended = "통화 연결을 복구하지 못했습니다."
            return
        }
        val joined = participants.joined
        if (participants.connectedAt == null && seconds >= (if (joined) 60 else 30)) {
            ended = if (joined || incoming) PEER_CONNECTION_FAILED else "상대방이 응답하지 않았습니다."
            return
        }
        if (joined && mediaEvents) {
            val flags = (if (micOn) "1" else "0") + (if (cameraOn && !privacyLocked) "1" else "0") + (if (sharing) "1" else "0")
            if (flags != lastMedia || seconds % 15 == 0) {
                outgoing.trySend(start.control("MEDIA").copy(sdp = flags))
                lastMedia = flags
            }
        }
        if (joined && seconds % 15 == 0) media.sampleQuality()
        if (joined && seconds % 30 == 0) outgoing.trySend(start.control("KEEP_ALIVE"))
        participants.expire(seconds)
    }

    private suspend fun receive(signal: CallSignal) {
        if (!start.sameCall(signal)) return
        val reason = signal.terminalReason
        when {
            reason != null -> ended = reason
            !signal.error.isNullOrBlank() -> {
                signal.targetEmail?.let { participants.fail(it, seconds) }
                warning = signal.error
            }
            signal.type == "RESUMED" -> {
                if (reconnectingSince == null) return
                reconnectingSince = null
                participants.resumed(signal.joined.orEmpty(), selfEmail, seconds)
            }
            else -> {
                if (signal.type in setOf("REPLACED", "REJOIN", "ACCEPT")) lastMedia = ""
                participants.receive(signal, seconds)
            }
        }
    }
}
