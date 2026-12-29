package com.kwanwoo.app.feature.chat

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.kwanwoo.app.LocalWindowsFrame
import com.kwanwoo.app.core.network.ApiException
import dev.onvoid.webrtc.CreateSessionDescriptionObserver
import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCAnswerOptions
import dev.onvoid.webrtc.RTCConfiguration
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCIceGatheringState
import dev.onvoid.webrtc.RTCIceServer
import dev.onvoid.webrtc.RTCOfferOptions
import dev.onvoid.webrtc.RTCPeerConnection
import dev.onvoid.webrtc.RTCPeerConnectionState
import dev.onvoid.webrtc.RTCRtpSender
import dev.onvoid.webrtc.RTCRtpTransceiver
import dev.onvoid.webrtc.RTCRtpTransceiverDirection
import dev.onvoid.webrtc.RTCRtpTransceiverInit
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.RTCStatsType
import dev.onvoid.webrtc.SetSessionDescriptionObserver
import dev.onvoid.webrtc.media.MediaDevices
import dev.onvoid.webrtc.media.MediaStreamTrack
import dev.onvoid.webrtc.media.audio.AudioDevice
import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioDeviceModuleBase
import dev.onvoid.webrtc.media.audio.AudioOptions
import dev.onvoid.webrtc.media.audio.AudioTrack
import dev.onvoid.webrtc.media.audio.CustomAudioSource
import dev.onvoid.webrtc.media.video.CustomVideoSource
import dev.onvoid.webrtc.media.video.VideoDesktopSource
import dev.onvoid.webrtc.media.video.VideoDeviceSource
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.desktop.ScreenCapturer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.awt.EventQueue
import javax.swing.JOptionPane
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Composable
internal actual fun rememberCallMedia(roomVoice: Boolean): CallMedia = remember(roomVoice) { WindowsCallMedia() }

internal class WindowsCallMedia(
    private val createDevices: () -> AudioDeviceModuleBase = { AudioDeviceModule() },
) : CallMedia {
    private var devices: AudioDeviceModuleBase? = null
    private var factory: PeerConnectionFactory? = null
    private var microphone: AudioTrack? = null
    private var camera: VideoDeviceSource? = null
    private var cameraTrack: VideoTrack? = null
    private var cameraIndex = 0
    private var cameraEnabled = false
    private var screen: VideoDesktopSource? = null
    private var screenTrack: VideoTrack? = null
    override var listenOnly = false
        private set
    private var receiveVideo = false
    private var inputId: String? = null
    private var outputId: String? = null
    private var closed = false
    private lateinit var configuration: RTCConfiguration
    private lateinit var emit: (CallEvent) -> Unit
    private val peers = mutableMapOf<String, RTCPeerConnection>()
    private val senders = mutableMapOf<String, RTCRtpSender>()
    private val audio = mutableMapOf<String, AudioTrack>()
    private val video = WindowsVideo()

    override suspend fun prepare(
        video: Boolean, incoming: Boolean, servers: List<RtcIceServer>,
        listenOnly: Boolean, event: (CallEvent) -> Unit,
    ) {
        emit = event
        try {
            configuration = RTCConfiguration().apply {
                iceServers = servers.map { server ->
                    RTCIceServer().apply {
                        urls = server.urls
                        username = server.username.orEmpty()
                        password = server.credential.orEmpty()
                    }
                }
            }
            val module = createDevices()
            devices = module
            val engine = PeerConnectionFactory(module)
            factory = engine
            receiveVideo = video
            this.listenOnly = listenOnly || !openInputs(module, engine, video)
        } catch (_: LinkageError) {
            throw ApiException("Windows 통화 라이브러리를 불러오지 못했습니다.")
        }
    }

    private fun openInputs(module: AudioDeviceModuleBase, engine: PeerConnectionFactory, video: Boolean): Boolean {
        try {
            if (module.recordingDevices.isEmpty()) return false
            module.initRecording()
            val source = engine.createAudioSource(AudioOptions().apply {
                echoCancellation = true
                noiseSuppression = true
                autoGainControl = true
            })
            microphone = engine.createAudioTrack("mic", source)
            if (video) {
                val sourceCamera = VideoDeviceSource()
                camera = sourceCamera
                startCamera()
                cameraEnabled = true
                cameraTrack = engine.createVideoTrack("camera", sourceCamera)
                this.video.attach(null, cameraTrack)
            }
            return true
        } catch (_: Exception) {
            // A partial video setup must not turn into an audio-only broadcast.
            runCatching { camera?.stop() }
            cameraTrack?.dispose()
            camera?.dispose()
            microphone?.dispose()
            runCatching { module.stopRecording() }
            cameraEnabled = false
            cameraTrack = null
            camera = null
            microphone = null
            return false
        }
    }

    // webrtc-java requires a track to specify the media kind. These empty sources
    // never open a capture device, and are detached before creating the offer.
    private fun addReceivers(pc: RTCPeerConnection, engine: PeerConnectionFactory) {
        fun receive(track: MediaStreamTrack) {
            try {
                track.isEnabled = false
                val options = RTCRtpTransceiverInit().apply { direction = RTCRtpTransceiverDirection.RECV_ONLY }
                pc.removeTrack(pc.addTransceiver(track, options).sender)
            } finally {
                track.dispose()
            }
        }
        val audioSource = CustomAudioSource()
        try { receive(engine.createAudioTrack("receive-audio", audioSource)) } finally { audioSource.dispose() }
        if (receiveVideo) {
            val videoSource = CustomVideoSource()
            try { receive(engine.createVideoTrack("receive-video", videoSource)) } finally { videoSource.dispose() }
        }
    }

    private fun connection(peer: String, offering: Boolean): RTCPeerConnection = peers.getOrPut(peer) {
        val engine = checkNotNull(factory)
        val pc = engine.createPeerConnection(configuration, object : PeerConnectionObserver {
            override fun onIceCandidate(candidate: RTCIceCandidate) {
                emit(CallEvent.LocalIce(peer, Candidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex)))
            }

            override fun onConnectionChange(state: RTCPeerConnectionState) {
                when (state) {
                    RTCPeerConnectionState.CONNECTED -> emit(CallEvent.Connection(peer, true))
                    RTCPeerConnectionState.DISCONNECTED, RTCPeerConnectionState.FAILED -> emit(CallEvent.Connection(peer, false))
                    else -> Unit
                }
            }

            override fun onTrack(transceiver: RTCRtpTransceiver) {
                val track = transceiver.receiver.track
                EventQueue.invokeLater {
                    if (peer !in peers) return@invokeLater
                    when (track) {
                        is VideoTrack -> video.attach(peer, track)
                        is AudioTrack -> audio[peer] = track
                    }
                }
            }
        })
        try {
            if (listenOnly) {
                // Answerers reuse the receivers created by the remote offer.
                if (offering) addReceivers(pc, engine)
            } else {
                pc.addTrack(checkNotNull(microphone), listOf("call"))
                (screenTrack ?: cameraTrack)?.let { senders[peer] = pc.addTrack(it, listOf("call")) }
            }
            pc
        } catch (failure: Throwable) {
            pc.close()
            throw failure
        }
    }

    override suspend fun offer(peer: String, restart: Boolean): String {
        val pc = connection(peer, offering = true)
        val offer = createSdp { pc.createOffer(RTCOfferOptions().apply { iceRestart = restart }, it) }
        setSdp { pc.setLocalDescription(offer, it) }
        return offer.sdp
    }

    override suspend fun answer(peer: String, offer: String): String {
        val pc = connection(peer, offering = false)
        setSdp { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.OFFER, offer), it) }
        val answer = createSdp { pc.createAnswer(RTCAnswerOptions(), it) }
        setSdp { pc.setLocalDescription(answer, it) }
        return answer.sdp
    }

    override suspend fun receiveAnswer(peer: String, answer: String) {
        val pc = checkNotNull(peers[peer])
        setSdp { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.ANSWER, answer), it) }
    }

    override fun localSdp(peer: String, completeOnly: Boolean): String? {
        val pc = peers[peer] ?: return null
        if (completeOnly && pc.iceGatheringState != RTCIceGatheringState.COMPLETE) return null
        return pc.localDescription?.sdp
    }

    override fun addCandidate(peer: String, ice: Candidate) {
        peers[peer]?.addIceCandidate(RTCIceCandidate(ice.mid.orEmpty(), ice.line, ice.value))
    }

    override fun sampleQuality() {
        peers.values.firstOrNull()?.getStats { report ->
            val stats = report.stats.values
            val rtt = stats.firstNotNullOfOrNull { it.attributes["currentRoundTripTime"] as? Number } ?: return@getStats
            val inbound = stats.filter { it.type == RTCStatsType.INBOUND_RTP }
            fun count(key: String) = inbound.sumOf { (it.attributes[key] as? Number)?.toLong() ?: 0L }
            val lost = count("packetsLost").coerceAtLeast(0)
            val total = count("packetsReceived") + lost
            if (total > 0) emit(CallEvent.Quality((rtt.toDouble() * 1000).toInt(), 100.0 * lost / total))
        }
    }

    override fun microphone(enabled: Boolean) { microphone?.isEnabled = enabled }
    // Desktop routes audio to a playout device, with no phone earpiece mode.
    override val supportsSpeakerSwitch = false
    override fun useSpeakerForVideo() = false
    override fun speaker(enabled: Boolean) = false

    private fun deviceList(): List<Pair<Boolean, AudioDevice>> {
        val module = devices ?: return emptyList()
        val inputs = if (listenOnly) emptyList() else module.recordingDevices.map { true to it }
        return inputs + module.playoutDevices.map { false to it }
    }

    private fun id(input: Boolean, device: AudioDevice) = (if (input) "in:" else "out:") + device.descriptor

    override fun audioDevices(): List<CallAudioDevice> = deviceList().map { (input, device) ->
        val key = id(input, device)
        CallAudioDevice(key, device.name, input, key == if (input) inputId else outputId)
    }

    override fun selectDevice(id: String): Boolean = runCatching {
        val module = checkNotNull(devices)
        val (input, device) = deviceList().first { (input, device) -> id(input, device) == id }
        if (input) {
            module.setRecordingDevice(device)
            inputId = id
        } else {
            module.setPlayoutDevice(device)
            outputId = id
        }
    }.isSuccess

    private fun startCamera() {
        val cameras = MediaDevices.getVideoCaptureDevices()
        if (cameras.isEmpty()) throw ApiException("연결된 카메라가 없습니다.")
        cameraIndex %= cameras.size
        val device = cameras[cameraIndex]
        camera?.apply {
            setVideoCaptureDevice(device)
            MediaDevices.getVideoCaptureCapabilities(device).filter { it.width <= 1280 && it.frameRate <= 30 }
                .maxByOrNull { it.width * it.height * it.frameRate }?.let(::setVideoCaptureCapability)
            start()
        }
    }

    override fun camera(enabled: Boolean) {
        if (listenOnly || cameraEnabled == enabled) return
        cameraEnabled = enabled
        cameraTrack?.isEnabled = enabled
        if (screen == null) {
            if (!enabled) camera?.stop()
            else runCatching { startCamera() }.onFailure { emit(CallEvent.Warning("카메라를 켜지 못했습니다.")) }
        }
    }

    override fun switchCamera() {
        if (!cameraEnabled || screen != null) return
        runCatching {
            camera?.stop()
            cameraIndex++
            startCamera()
        }.onFailure { emit(CallEvent.Warning("카메라를 전환하지 못했습니다.")) }
    }

    @Composable
    override fun ShareControl() {
        if (listenOnly) return
        val owner = LocalWindowsFrame.current
        TextButton(onClick = {
            runCatching {
                val capturer = ScreenCapturer()
                val screens = try { capturer.desktopSources } finally { capturer.dispose() }
                check(screens.isNotEmpty())
                val labels = screens.mapIndexed { i, display -> "화면 ${i + 1}  ${display.title}" }.toTypedArray()
                val choice = JOptionPane.showInputDialog(owner, "선택한 화면 전체가 통화 상대에게 표시됩니다.",
                    "화면 공유", JOptionPane.QUESTION_MESSAGE, null, labels, labels.first()) ?: return@runCatching
                if (closed || screen != null) return@runCatching
                val source = VideoDesktopSource()
                screen = source
                source.setSourceId(screens[labels.indexOf(choice)].id, false)
                source.setFrameRate(15)
                source.setMaxFrameSize(1920, 1080)
                source.start()
                val track = checkNotNull(factory).createVideoTrack("screen", source)
                screenTrack = track
                senders.values.forEach { it.replaceTrack(track) }
                video.attach(null, track)
                if (cameraEnabled) camera?.stop()
                emit(CallEvent.Sharing(true))
            }.onFailure {
                stopSharing()
                emit(CallEvent.Warning("화면을 공유하지 못했습니다."))
            }
        }) { Text("화면 공유") }
    }

    override fun stopSharing() {
        val source = screen ?: return
        screen = null
        senders.values.forEach { runCatching { it.replaceTrack(cameraTrack) } }
        video.attach(null, if (closed) null else cameraTrack)
        source.stop()
        screenTrack?.dispose()
        screenTrack = null
        source.dispose()
        if (!closed && cameraEnabled) runCatching { startCamera() }
        emit(CallEvent.Sharing(false))
    }

    @Composable
    override fun Video(peer: String?, modifier: Modifier) = video.Render(peer, modifier)

    override fun remove(peer: String) {
        video.attach(peer, null)
        senders.remove(peer)
        audio.remove(peer)
        peers.remove(peer)?.let { pc ->
            // Detach senders before releasing local tracks shared by multiple peers.
            pc.senders.forEach { it.replaceTrack(null) }
            pc.close()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        peers.keys.toList().forEach(::remove)
        stopSharing()
        video.attach(null, null)
        if (cameraEnabled) camera?.stop()
        cameraTrack?.dispose()
        camera?.dispose()
        microphone?.dispose()
        factory?.dispose()
        devices?.dispose()
        devices = null
        factory = null
    }
}

private suspend fun createSdp(create: (CreateSessionDescriptionObserver) -> Unit): RTCSessionDescription =
    suspendCancellableCoroutine { continuation ->
        create(object : CreateSessionDescriptionObserver {
            override fun onSuccess(description: RTCSessionDescription) = continuation.resume(description)
            override fun onFailure(error: String) =
                continuation.resumeWithException(ApiException("통화 연결 정보를 만들지 못했습니다."))
        })
    }

private suspend fun setSdp(set: (SetSessionDescriptionObserver) -> Unit) =
    suspendCancellableCoroutine<Unit> { continuation ->
        set(object : SetSessionDescriptionObserver {
            override fun onSuccess() = continuation.resume(Unit)
            override fun onFailure(error: String) =
                continuation.resumeWithException(ApiException("통화 연결 정보를 적용하지 못했습니다."))
        })
    }
