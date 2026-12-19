package com.kwanwoo.app.feature.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.kwanwoo.app.core.network.ApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Composable
internal actual fun rememberCallMedia(roomVoice: Boolean): CallMedia {
    val context = LocalContext.current.applicationContext
    val permission = remember { CompletableDeferred<Boolean>() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permission.complete(it.isNotEmpty() && it.values.all { allowed -> allowed })
    }
    DisposableEffect(permission) {
        onDispose { permission.complete(false) }
    }
    return remember(context, launcher, roomVoice) {
        AndroidCallMedia(context, roomVoice) { video ->
            val required = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (video) add(Manifest.permission.CAMERA)
            }
            val missing = required.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) {
                launcher.launch(missing.toTypedArray())
                if (!permission.await()) throw ApiException(
                    if (video) "설정에서 마이크와 카메라 권한을 허용해 주세요." else "설정에서 마이크 권한을 허용해 주세요.",
                )
            }
        }
    }
}

private object RtcRuntime {
    private var initialized = false
    @Synchronized fun initialize(context: Context) {
        if (initialized) return
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(false).createInitializationOptions())
        initialized = true
    }
}

private class AndroidCallMedia(
    private val context: Context,
    private val roomVoice: Boolean,
    private var permissions: (suspend (Boolean) -> Unit)?,
) : CallMedia {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var event: (CallEvent) -> Unit
    private var audio: CallAudio? = null
    private var inputs: CallInputs? = null
    private var audioModule: JavaAudioDeviceModule? = null
    private var system: AndroidCall? = null
    private var capturing = false
    private var screen: CallProjection? = null
    private var awaitingConsent = false
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var mic: AudioTrack? = null
    private var camera: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var front by mutableStateOf(true)
    private val tracks = mutableMapOf<String?, VideoTrack>()
    private val renderers = mutableMapOf<SurfaceViewRenderer, String?>()
    private val connections = mutableMapOf<String, PeerConnection>()
    private lateinit var iceServers: List<PeerConnection.IceServer>
    private var closed = false

    override suspend fun prepare(video: Boolean, incoming: Boolean, servers: List<RtcIceServer>, event: (CallEvent) -> Unit) {
        try {
            permissions?.invoke(video)
        } finally {
            // Do not retain an ActivityResultLauncher after the UI grants access.
            permissions = null
        }
        this.event = event
        RtcRuntime.initialize(context)
        iceServers = servers.map {
            PeerConnection.IceServer.builder(it.urls).setUsername(it.username.orEmpty())
                .setPassword(it.credential.orEmpty()).createIceServer()
        }
        val call = if (roomVoice) null else AndroidCall(context, video, incoming, event, { mic?.setEnabled(it) }, ::capture, ::stopSharing)
        system = call
        if (call == null || !call.start()) {
            audio = CallAudio(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager, event)
            audio?.start()
        }
        val module = JavaAudioDeviceModule.builder(context).createAudioDeviceModule()
        audioModule = module
        inputs = CallInputs(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager, module)
        val builder = PeerConnectionFactory.builder().setAudioDeviceModule(module)
        if (video) {
            val graphics = EglBase.create().also { egl = it }
            builder.setVideoEncoderFactory(DefaultVideoEncoderFactory(graphics.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(graphics.eglBaseContext))
        }
        val rtc = builder.createPeerConnectionFactory().also { factory = it }
        val source = rtc.createAudioSource(MediaConstraints()).also { audioSource = it }
        mic = rtc.createAudioTrack("mic", source)
        call?.applyMute()
        if (video) prepareCamera(rtc)
    }

    private fun prepareCamera(rtc: PeerConnectionFactory) {
        val devices: CameraEnumerator = if (Camera2Enumerator.isSupported(context)) Camera2Enumerator(context)
            else Camera1Enumerator(true)
        val names = devices.deviceNames
        val name = names.firstOrNull(devices::isFrontFacing) ?: names.firstOrNull()
            ?: throw ApiException("사용할 카메라를 찾지 못했습니다.")
        front = devices.isFrontFacing(name)
        val capturer = devices.createCapturer(name, object : CameraVideoCapturer.CameraEventsHandler {
            private fun interrupted() {
                main.post {
                    if (!closed && capturing) {
                        capture(false)
                        event(CallEvent.Warning("카메라가 중단되었습니다. 음성 통화는 계속됩니다."))
                    }
                }
            }
            override fun onCameraError(error: String) = interrupted()
            override fun onCameraDisconnected() = interrupted()
            override fun onCameraFreezed(error: String) = interrupted()
            override fun onCameraOpening(cameraName: String) = Unit
            override fun onCameraClosed() = Unit
            override fun onFirstFrameAvailable() = Unit
        }) ?: throw ApiException("카메라를 열 수 없습니다.")
        camera = capturer
        val source = rtc.createVideoSource(false).also { videoSource = it }
        helper = SurfaceTextureHelper.create("CallCamera", egl!!.eglBaseContext)
            ?: throw ApiException("영상 처리를 시작할 수 없습니다.")
        capturer.initialize(helper, context, source.capturerObserver)
        tracks[null] = rtc.createVideoTrack("camera", source)
        system?.updateCamera()
    }

    private fun capture(enabled: Boolean) {
        val track = tracks[null] ?: return
        if (closed || screen != null) return
        track.setEnabled(enabled)
        if (enabled == capturing) return
        capturing = enabled
        if (enabled) camera?.startCapture(640, 480, 24) else camera?.stopCapture()
    }

    @Composable
    override fun ShareControl() {
        ProjectionButton(onRequest = { awaitingConsent = true }, onResult = { result ->
            if (awaitingConsent && result != null) share(result)
            awaitingConsent = false
        }, onError = { event(CallEvent.Warning("이 기기에서 화면 공유를 시작하지 못했습니다.")) })
    }

    private fun share(consent: Intent) {
        val call = system ?: return
        val source = videoSource ?: return
        if (closed || screen != null || !AndroidCallHost.canCapture(context)) return
        if (!call.projection(true)) {
            event(CallEvent.Warning("화면 공유 서비스를 시작하지 못했습니다."))
            return
        }
        try {
            capture(false)
            val projection = CallProjection(context, main, source, egl!!.eglBaseContext) {
                if (screen === it) stopSharing()
            }
            screen = projection
            projection.start(consent)
            tracks[null]?.setEnabled(true)
            event(CallEvent.Sharing(true))
        } catch (_: Exception) {
            stopSharing()
            if (call.sharing) {
                call.projection(false)
                call.updateCamera()
            }
            event(CallEvent.Warning("화면 공유를 시작하지 못했습니다."))
        }
    }

    override fun stopSharing() {
        awaitingConsent = false
        val projection = screen ?: return
        screen = null
        tracks[null]?.setEnabled(false)
        projection.close()
        system?.projection(false)
        if (!closed) {
            system?.updateCamera()
            event(CallEvent.Sharing(false))
        }
    }

    override fun connected() { system?.connected() }
    override fun microphone(enabled: Boolean) {
        if (roomVoice) mic?.setEnabled(enabled) else system?.mute(!enabled)
    }
    override fun camera(enabled: Boolean) { system?.camera(enabled) }

    override fun switchCamera() {
        if (closed || screen != null || !capturing) return
        camera?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                main.post { if (!closed) front = isFrontCamera }
            }
            override fun onCameraSwitchError(error: String) = event(CallEvent.Warning("카메라를 전환하지 못했습니다."))
        })
    }

    override fun useSpeakerForVideo() = audio?.useSpeakerForVideo() == true
    override fun speaker(enabled: Boolean) = audio?.speaker(enabled) ?: (system?.speaker(enabled) == true)

    override fun audioDevices(): List<CallAudioDevice> {
        if (closed) return emptyList()
        val mics = runCatching { inputs?.choices() }.getOrNull().orEmpty()
        return mics + runCatching { audio?.outputs() ?: system?.outputs() }.getOrNull().orEmpty()
    }

    override fun selectDevice(id: String): Boolean = !closed && runCatching {
        if (id.startsWith("mic-")) inputs?.select(id) == true
        else audio?.output(id) ?: (system?.output(id) == true)
    }.getOrDefault(false)

    private fun connection(peer: String): PeerConnection {
        connections[peer]?.let { return it }
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        }
        val observer = PeerObserver(peer)
        val pc = factory?.createPeerConnection(config, observer) ?: throw ApiException("통화 연결을 만들지 못했습니다.")
        observer.owner = pc
        connections[peer] = pc
        pc.addTrack(checkNotNull(mic), listOf("study"))
        tracks[null]?.let { pc.addTrack(it, listOf("study")) }
        return pc
    }

    private inner class PeerObserver(private val peer: String) : PeerConnection.Observer {
        lateinit var owner: PeerConnection
        private fun dispatch(block: () -> Unit) {
            main.post { if (!closed && connections[peer] === owner) block() }
        }
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = dispatch {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> event(CallEvent.Connection(peer, true))
                PeerConnection.PeerConnectionState.DISCONNECTED, PeerConnection.PeerConnectionState.FAILED ->
                    event(CallEvent.Connection(peer, false))
                else -> Unit
            }
        }
        override fun onIceCandidate(ice: IceCandidate) = dispatch {
            event(CallEvent.LocalIce(peer, Candidate(ice.sdp, ice.sdpMid, ice.sdpMLineIndex)))
        }
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
            val track = receiver.track() as? VideoTrack ?: return
            dispatch {
                detachTrack(peer)
                tracks[peer] = track
                renderers.filterValues { it == peer }.keys.forEach(track::addSink)
            }
        }
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    override fun localSdp(peer: String, completeOnly: Boolean): String? {
        val pc = connections[peer] ?: return null
        if (completeOnly && pc.iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE) return null
        return pc.localDescription?.description
    }

    override suspend fun offer(peer: String, restart: Boolean): String {
        val pc = connection(peer)
        if (restart) pc.restartIce()
        val offer = checkNotNull(sdp { pc.createOffer(it, MediaConstraints()) })
        sdp { pc.setLocalDescription(it, offer) }
        return offer.description
    }

    override suspend fun answer(peer: String, offer: String): String {
        val pc = connection(peer)
        sdp { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offer)) }
        val answer = checkNotNull(sdp { pc.createAnswer(it, MediaConstraints()) })
        sdp { pc.setLocalDescription(it, answer) }
        return answer.description
    }

    override suspend fun receiveAnswer(peer: String, answer: String) {
        val pc = checkNotNull(connections[peer])
        sdp { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
    }

    private suspend fun sdp(start: (SdpObserver) -> Unit): SessionDescription? =
        suspendCancellableCoroutine { continuation ->
            start(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) = continuation.resume(description)
                override fun onSetSuccess() = continuation.resume(null)
                override fun onCreateFailure(error: String) = fail()
                override fun onSetFailure(error: String) = fail()
                private fun fail() = continuation.resumeWithException(ApiException("통화 설정을 교환하지 못했습니다."))
            })
        }

    override fun addCandidate(peer: String, ice: Candidate) {
        connections[peer]?.addIceCandidate(IceCandidate(ice.mid, ice.line, ice.value))
    }

    @Composable
    override fun Video(peer: String?, modifier: Modifier) {
        val mirror = peer == null && front
        AndroidView(
            factory = { viewContext ->
                SurfaceViewRenderer(viewContext).apply {
                    if (!closed) {
                        init(egl!!.eglBaseContext, null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                        renderers[this] = peer
                        tracks[peer]?.addSink(this)
                    }
                }
            },
            modifier = modifier,
            update = { if (!closed) it.setMirror(mirror) },
            onRelease = ::release,
        )
    }

    private fun release(view: SurfaceViewRenderer) {
        if (!renderers.containsKey(view)) return
        tracks[renderers.remove(view)]?.removeSink(view)
        view.release()
    }

    private fun detachTrack(peer: String) {
        val track = tracks.remove(peer) ?: return
        renderers.filterValues { it == peer }.keys.forEach(track::removeSink)
    }

    override fun sampleQuality() {
        val deliver = event
        connections.values.firstOrNull()?.getStats { report ->
            var received = 0.0
            var lost = 0.0
            var delay: Double? = null
            for (stat in report.statsMap.values) {
                val data = stat.members
                if (stat.type == "candidate-pair" && data["state"] == "succeeded" && data["nominated"] == true)
                    delay = (data["currentRoundTripTime"] as? Number)?.toDouble()
                if (stat.type == "inbound-rtp") {
                    received += (data["packetsReceived"] as? Number)?.toDouble() ?: 0.0
                    lost += maxOf(0.0, (data["packetsLost"] as? Number)?.toDouble() ?: 0.0)
                }
            }
            val seconds = delay
            if (seconds != null && seconds in 0.0..60.0 && received + lost > 0)
                deliver(CallEvent.Quality((seconds * 1000).toInt(), 100 * lost / (received + lost)))
        }
    }

    override fun remove(peer: String) {
        detachTrack(peer)
        connections.remove(peer)?.dispose()
    }

    override fun close() {
        if (closed) return
        closed = true
        stopSharing()
        system?.close()
        system = null
        permissions = null
        renderers.keys.toList().forEach(::release)
        connections.keys.toList().forEach(::remove)
        runCatching { camera?.stopCapture() }
        camera?.dispose()
        tracks.remove(null)?.dispose()
        videoSource?.dispose()
        helper?.dispose()
        mic?.dispose()
        audioSource?.dispose()
        factory?.dispose()
        inputs = null
        audioModule?.release()
        audioModule = null
        egl?.release()
        audio?.close()
    }
}
