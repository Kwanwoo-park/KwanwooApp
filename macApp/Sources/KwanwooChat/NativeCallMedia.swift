@preconcurrency import AVFoundation
@preconcurrency import WebRTC

@preconcurrency import ChatAudio

// Only an explicit dial
// or accept action reaches prepare(), never the incoming-call listener.
@MainActor
final class NativeCallMedia: CallMedia {
    var onEvent: ((MediaEvent) -> Void)?
    private var factory: RTCPeerConnectionFactory?
    private var servers = [RTCIceServer]()
    private var peers = [String: PeerConnection]()
    private var mic: RTCAudioTrack?
    private var capturer: RTCCameraVideoCapturer?
    private var cameraTrack: RTCVideoTrack?
    private var sharing: ScreenShare?
    private var screenTrack: RTCVideoTrack?
    private(set) var cameraID: String?
    private var playAudio = true
    let device = CallAudioDevice()
    private var inputID: UInt32 = 0
    private var outputID: UInt32 = 0
    func setRoute(mic: Bool, id: UInt32) {
        guard id != 0, id != (mic ? inputID : outputID) else { return }
        if mic { inputID = id } else { outputID = id }
        device.selectInput(mic, device: id)
    }
    private var closed = false
    private var cameraRevision = 0
    private var observers: [NSObjectProtocol] = []

    var cameras: [CameraChoice] {
        guard cameraTrack != nil else { return [] }
        return RTCCameraVideoCapturer.captureDevices().map { CameraChoice(id: $0.uniqueID, name: $0.localizedName) }
    }

    func prepare(video: Bool, servers: [CallServer]) async throws {
        guard await AVCaptureDevice.requestAccess(for: .audio) else {
            throw ChatError.rejected(0, "시스템 설정의 개인정보 보호 및 보안에서 마이크를 허용해 주세요.")
        }
        try checkActive()
        if video {
            guard await AVCaptureDevice.requestAccess(for: .video) else {
                throw ChatError.rejected(0, "시스템 설정의 개인정보 보호 및 보안에서 카메라를 허용해 주세요.")
            }
            try checkActive()
        }
        self.servers = servers.map { RTCIceServer(urlStrings: $0.urls, username: $0.username, credential: $0.credential) }
        setRoute(mic: true, id: AudioRoute.current(input: true))
        setRoute(mic: false, id: AudioRoute.current(input: false))
        device.failure = { [weak self] input in
            Task { @MainActor in
                guard let self, !self.closed else { return }
                if input { self.inputID = 0 } else { self.outputID = 0 }
                self.onEvent?(.warning(input ? "마이크를 시작하지 못했습니다. 소리 설정을 확인해 주세요." :
                                             "스피커를 시작하지 못했습니다. 소리 설정을 확인해 주세요."))
            }
        }
        let factory = PeerConnection.factory(audio: device)
        self.factory = factory
        let source = factory.audioSource(with: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil))
        mic = factory.audioTrack(with: source, trackId: "mic")
        if video {
            let source = factory.videoSource()
            capturer = RTCCameraVideoCapturer(delegate: source)
            cameraTrack = factory.videoTrack(with: source, trackId: "camera")
            try await camera(true, device: nil)
            for event in [AVCaptureDevice.wasConnectedNotification, AVCaptureDevice.wasDisconnectedNotification] {
                observers.append(NotificationCenter.default.addObserver(forName: event, object: nil, queue: .main) { [weak self] _ in
                    Task { @MainActor in self?.onEvent?(.devices) }
                })
            }
        }
    }

    private func checkActive() throws {
        try Task.checkCancellation()
        if closed { throw CancellationError() }
    }

    func microphone(_ on: Bool) { device.micEnabled = on; mic?.isEnabled = on || device.mixEnabled }
    func playback(_ on: Bool) {
        playAudio = on
        for peer in peers.values { peer.playback(on) }
    }

    func pauseCamera() {
        stopCamera()
        onEvent?(.video("", nil))
    }

    private func stopCamera() {
        cameraRevision += 1
        cameraTrack?.isEnabled = false
        capturer?.stopCapture()
    }

    func camera(_ enabled: Bool, device: String?) async throws {
        try checkActive()
        guard let cameraTrack, let capturer, sharing == nil else { throw ChatError.invalidResponse }
        if !enabled {
            stopCamera()
            onEvent?(.video("", nil))
            return
        }
        let devices = RTCCameraVideoCapturer.captureDevices()
        let revision = cameraRevision
        let explicit = device ?? cameraID.flatMap { prior in devices.contains { $0.uniqueID == prior } ? prior : nil }
        let preferred = explicit ?? AVCaptureDevice.default(for: .video)?.uniqueID
        guard let chosen = devices.first(where: { $0.uniqueID == preferred }) ?? (explicit == nil ? devices.first : nil) else {
            throw ChatError.rejected(0, "사용할 카메라를 찾지 못했습니다.")
        }
        func score(_ format: AVCaptureDevice.Format) -> Int32 {
            let size = CMVideoFormatDescriptionGetDimensions(format.formatDescription)
            return abs(size.width - 1280) + abs(size.height - 720)
        }
        guard let format = RTCCameraVideoCapturer.supportedFormats(for: chosen).min(by: { score($0) < score($1) }),
              let range = format.videoSupportedFrameRateRanges.max(by: { $0.maxFrameRate < $1.maxFrameRate }) else {
            throw ChatError.rejected(0, "지원하는 카메라 형식이 없습니다.")
        }
        let fps = Int(min(range.maxFrameRate, max(24, range.minFrameRate)))
        do {
            try await capturer.startCapture(with: chosen, format: format, fps: fps)
            guard cameraRevision == revision else { throw CancellationError() }
            try checkActive()
        } catch {
            cameraTrack.isEnabled = false
            await capturer.stopCapture()
            onEvent?(.video("", nil))
            throw ChatError.rejected(0, "카메라를 켤 수 없습니다. 연결과 권한을 확인해 주세요.")
        }
        cameraID = chosen.uniqueID
        cameraTrack.isEnabled = true
        onEvent?(.video("", cameraTrack))
    }

    func screen(_ enabled: Bool) {
        if !enabled { sharing?.finish(); return }
        shareScreen(systemAudio: false)
    }

    func shareScreen(systemAudio: Bool) {
        guard !closed, sharing == nil, let factory, cameraTrack != nil else { return }
        let source = factory.videoSource(forScreenCast: true)
        let track = factory.videoTrack(with: source, trackId: "screen")
        let share = ScreenShare(source: source, audio: systemAudio ? device : nil) { [weak self] in
            guard let self, !self.closed else { return }
            self.device.mixEnabled = systemAudio
            self.mic?.isEnabled = self.device.micEnabled || systemAudio
            self.stopCamera()
            self.screenTrack = track
            for peer in self.peers.values { peer.replaceVideo(track) }
            self.onEvent?(.video("", track))
            self.onEvent?(.sharing(true))
        } stopped: { [weak self] problem in
            guard let self else { return }
            self.sharing = nil
            self.device.mixEnabled = false
            self.mic?.isEnabled = !self.closed && self.device.micEnabled
            if let active = self.screenTrack, let camera = self.cameraTrack {
                active.isEnabled = false
                self.screenTrack = nil
                for peer in self.peers.values { peer.replaceVideo(camera) }
                self.onEvent?(.video("", nil))
            }
            self.onEvent?(.sharing(false))
            if let problem { self.onEvent?(.warning(problem)) }
        }
        sharing = share
        share.choose()
    }

    private func connection(_ peer: String) throws -> PeerConnection {
        try checkActive()
        if let current = peers[peer] { return current }
        guard let factory, let mic else { throw ChatError.disconnected }
        let link = try PeerConnection(id: peer, factory: factory, servers: servers,
                                      microphone: mic, video: screenTrack ?? cameraTrack, playAudio: playAudio) { [weak self] in
            self?.onEvent?($0)
        }
        peers[peer] = link
        return link
    }
    func offer(_ peer: String, restart: Bool) async throws -> String {
        try await connection(peer).offer(restart: restart)
    }
    func answer(_ peer: String, offer: String) async throws -> String {
        try await connection(peer).answer(offer)
    }
    func receiveAnswer(_ peer: String, sdp: String) async throws {
        guard let current = peers[peer] else { throw ChatError.disconnected }
        try await current.receiveAnswer(sdp)
    }
    func addCandidate(_ peer: String, _ ice: IceCandidate) { peers[peer]?.add(ice) }
    func sampleQuality(_ completion: @escaping @MainActor @Sendable (Int32, Double) -> Void) {
        peers.values.first?.sampleQuality(completion)
    }

    func remove(_ peer: String) { peers.removeValue(forKey: peer)?.close() }

    func close() {
        guard !closed else { return }
        closed = true
        device.failure = nil
        device.micEnabled = false
        device.mixEnabled = false
        observers.forEach(NotificationCenter.default.removeObserver)
        observers.removeAll()
        onEvent = nil
        mic?.isEnabled = false
        sharing?.finish()
        stopCamera()
        for peer in peers.values { peer.close() }
        peers.removeAll()
        servers.removeAll()
        screenTrack = nil
        cameraTrack = nil
        capturer = nil
        mic = nil
        factory = nil
    }
}
