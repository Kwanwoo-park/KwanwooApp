import AVFoundation
import Foundation
import Shared
import ReplayKit
import UIKit
import WebRTC

final class NativeRtcFactory: NSObject, IosRtcFactory {
    private static let initialized = RTCInitializeSSL()

    func create() -> IosRtcEngine {
        _ = Self.initialized
        return NativeCallMedia()
    }
}

private let negotiationError = "통화 설정을 교환하지 못했습니다."

private final class NativeCallMedia: NSObject, IosRtcEngine {
    private var events: IosRtcEvents?
    private var factory: RTCPeerConnectionFactory?
    private var iceServers = [RTCIceServer]()
    private var peers = [String: RTCPeerConnection]()
    private var microphoneTrack: RTCAudioTrack?
    private var capturer: RTCCameraVideoCapturer?
    private var videoSource: RTCVideoSource?
    private var screen: CallScreenSource?
    private var position: AVCaptureDevice.Position = .front
    private var tracks = [String: RTCVideoTrack]()
    private var views = [String: RTCMTLVideoView]()
    private let local = ""
    private var previousIdleTimer: Bool?
    private let audio = CallAudio()
    private var picture: CallPictureInPicture?
    private var wantsCamera = false
    private var capturing = false
    private var backgroundCamera = false
    private var locked = false
    private var incoming = false
    private var closed = false

    private var roomVoice = false
    private var receiveVideo = false
    private(set) var listenOnly = false

    func localSdp(peer: String, completeOnly: Bool) -> String? {
        guard let pc = peers[peer], !completeOnly || pc.iceGatheringState == .complete else { return nil }
        return pc.localDescription?.sdp
    }

    func prepare(video: Bool, incoming: Bool, roomVoice: Bool, listenOnly: Bool,
                 servers: [RtcIceServer], events: IosRtcEvents, completion: IosRtcCompletion) {
        self.roomVoice = roomVoice
        self.events = events
        self.incoming = incoming
        receiveVideo = video
        iceServers = servers.map { RTCIceServer(urlStrings: $0.urls, username: $0.username, credential: $0.credential) }
        if listenOnly || AVCaptureDevice.default(for: .audio) == nil ||
            (video && RTCCameraVideoCapturer.captureDevices().isEmpty) {
            start(listenOnly: true, completion: completion)
            return
        }
        requestAccess(.audio) { [weak self] granted in
            guard let self, !self.closed else { return }
            if granted && video {
                self.requestAccess(.video) { [weak self] allowed in
                    guard let self, !self.closed else { return }
                    self.start(listenOnly: !allowed, completion: completion)
                }
            } else {
                self.start(listenOnly: !granted, completion: completion)
            }
        }
    }

    private func requestAccess(_ type: AVMediaType, completion: @escaping (Bool) -> Void) {
        AVCaptureDevice.requestAccess(for: type) { allowed in
            DispatchQueue.main.async { completion(allowed) }
        }
    }

    private func start(listenOnly: Bool, completion: IosRtcCompletion) {
        self.listenOnly = listenOnly
        audio.onEnd = { [weak self] in
            self?.microphoneTrack?.isEnabled = false
            self?.camera(enabled: false)
            self?.events?.problem(message: "통화가 종료되었습니다.", fatal: true)
        }
        audio.onMute = { [weak self] muted in
            self?.microphoneTrack?.isEnabled = !muted
            self?.events?.mute(muted: muted)
        }
        audio.onOutput = { [weak self] loud in self?.events?.output(speaker: loud) }
        audio.start(video: receiveVideo, incoming: incoming, roomVoice: roomVoice, listenOnly: listenOnly) { [weak self] success in
            guard let self, !self.closed else { return }
            guard success else {
                completion.finish(value: nil, error: "통화 오디오를 사용할 수 없습니다.")
                return
            }
            self.startTracks(completion: completion)
        }
    }

    func connected() { audio.connected() }

    func sampleQuality() {
        guard let pc = peers.values.first else { return }
        pc.statistics { [weak self] report in
            var received = 0.0, lost = 0.0
            var rtt: Double?
            for stat in report.statistics.values {
                let fields = stat.values
                if stat.type == "candidate-pair", fields["state"] as? String == "succeeded",
                   (fields["nominated"] as? NSNumber)?.boolValue == true {
                    rtt = (fields["currentRoundTripTime"] as? NSNumber)?.doubleValue
                }
                if stat.type == "inbound-rtp" {
                    received += (fields["packetsReceived"] as? NSNumber)?.doubleValue ?? 0
                    lost += max(0, (fields["packetsLost"] as? NSNumber)?.doubleValue ?? 0)
                }
            }
            guard let rtt, (0...60).contains(rtt), received + lost > 0 else { return }
            let delay = Int32((rtt * 1000).rounded())
            let loss = 100 * lost / (received + lost)
            DispatchQueue.main.async { [weak self] in
                self?.events?.quality(rttMs: delay, loss: loss)
            }
        }
    }

    private func makeFactory() -> RTCPeerConnectionFactory {
        let encoder = RTCDefaultVideoEncoderFactory()
        let decoder = RTCDefaultVideoDecoderFactory()
        if listenOnly {
            return RTCPeerConnectionFactory(encoderFactory: encoder, decoderFactory: decoder, audioDevice: PlaybackDevice())
        }
        return RTCPeerConnectionFactory(encoderFactory: encoder, decoderFactory: decoder)
    }

    private func startTracks(completion: IosRtcCompletion) {
        let factory = makeFactory()
        self.factory = factory
        previousIdleTimer = UIApplication.shared.isIdleTimerDisabled
        UIApplication.shared.isIdleTimerDisabled = receiveVideo
        if receiveVideo {
            picture = CallPictureInPicture()
            picture?.visibilityChanged = { [weak self] in self?.updateCapture() }
        }
        guard !listenOnly else {
            completion.finish(value: nil, error: nil)
            return
        }
        let source = factory.audioSource(with: constraints)
        microphoneTrack = factory.audioTrack(with: source, trackId: "mic")
        guard receiveVideo else {
            completion.finish(value: nil, error: nil)
            return
        }
        let cameraSource = factory.videoSource()
        videoSource = cameraSource
        capturer = RTCCameraVideoCapturer(delegate: cameraSource)
        tracks[local] = factory.videoTrack(with: cameraSource, trackId: "camera")
        if #available(iOS 16.0, *), let session = capturer?.captureSession,
           session.isMultitaskingCameraAccessSupported {
            session.beginConfiguration()
            session.isMultitaskingCameraAccessEnabled = true
            session.commitConfiguration()
            backgroundCamera = true
        }
        wantsCamera = true
        let center = NotificationCenter.default
        for name in [UIApplication.didEnterBackgroundNotification, UIApplication.didBecomeActiveNotification,
                     UIApplication.protectedDataWillBecomeUnavailableNotification,
                     UIApplication.protectedDataDidBecomeAvailableNotification] {
            center.addObserver(self, selector: #selector(visibilityChanged(_:)), name: name, object: nil)
        }
        if cameraAllowed { capture(at: .front, completion: completion) }
        else {
            tracks[local]?.isEnabled = false
            completion.finish(value: nil, error: nil)
        }
    }

    private func capture(at requested: AVCaptureDevice.Position, completion: IosRtcCompletion? = nil) {
        let devices = RTCCameraVideoCapturer.captureDevices()
        let device = devices.first { $0.position == requested } ?? (completion == nil ? nil : devices.first)
        guard let device, let capturer else {
            cameraError("사용할 카메라를 찾지 못했습니다.", completion: completion)
            return
        }
        func score(_ format: AVCaptureDevice.Format) -> Int32 {
            let size = CMVideoFormatDescriptionGetDimensions(format.formatDescription)
            return abs(size.width - 640) + abs(size.height - 480)
        }
        let formats = RTCCameraVideoCapturer.supportedFormats(for: device)
        guard let format = formats.min(by: { score($0) < score($1) }),
              let range = format.videoSupportedFrameRateRanges.max(by: { $0.maxFrameRate < $1.maxFrameRate }) else {
            cameraError("지원되는 카메라 형식이 없습니다.", completion: completion)
            return
        }
        let fps = Int(min(range.maxFrameRate, max(24, range.minFrameRate)))
        capturing = true
        capturer.startCapture(with: device, format: format, fps: fps) { [weak self] error in
            DispatchQueue.main.async {
                guard let self, !self.closed else { return }
                if error != nil {
                    self.capturing = false
                    if !self.cameraAllowed { completion?.finish(value: nil, error: nil); return }
                    self.cameraError("카메라를 열 수 없습니다.", completion: completion)
                    return
                }
                self.position = device.position
                self.views[self.local]?.transform = self.mirror
                completion?.finish(value: nil, error: nil)
            }
        }
    }

    private func cameraError(_ message: String, completion: IosRtcCompletion?) {
        guard let completion else {
            events?.problem(message: message, fatal: false)
            return
        }
        // Camera startup failed after permission was granted. No peer has been created yet.
        listenOnly = true
        wantsCamera = false
        capturing = false
        capturer?.stopCapture()
        capturer = nil
        tracks.removeValue(forKey: local)
        videoSource = nil
        microphoneTrack = nil
        factory = makeFactory()
        completion.finish(value: nil, error: nil)
    }

    private var mirror: CGAffineTransform {
        position == .front ? CGAffineTransform(scaleX: -1, y: 1) : .identity
    }

    func microphone(enabled: Bool) {
        microphoneTrack?.isEnabled = enabled
        audio.mute(!enabled)
    }

    @objc private func visibilityChanged(_ notification: Notification) {
        if notification.name == UIApplication.protectedDataWillBecomeUnavailableNotification {
            locked = true
            stopSharing()
        }
        if notification.name == UIApplication.protectedDataDidBecomeAvailableNotification ||
            notification.name == UIApplication.didBecomeActiveNotification { locked = false }
        updateCapture()
    }

    private var cameraAllowed: Bool {
        !locked && screen?.active != true && wantsCamera && (UIApplication.shared.applicationState == .active ||
            (backgroundCamera && picture?.visible == true))
    }

    private func updateCapture() {
        guard !closed, let track = tracks[local] else { return }
        let enabled = cameraAllowed
        track.isEnabled = enabled || (!locked && screen?.active == true)
        if enabled == capturing { return }
        if enabled { capture(at: position) }
        else {
            capturing = false
            capturer?.stopCapture()
        }
    }

    func camera(enabled: Bool) {
        wantsCamera = enabled
        updateCapture()
    }

    func switchCamera() {
        guard !closed, cameraAllowed, tracks[local]?.isEnabled == true else { return }
        capture(at: position == .front ? .back : .front)
    }

    func sharingPicker() -> UIView? {
        guard !closed, !locked, screen == nil, let videoSource,
              let broadcast = CallScreenSource(source: videoSource) else { return nil }
        screen = broadcast
        broadcast.started = { [weak self] in
            guard let self, !self.closed, !self.locked else { return }
            self.updateCapture()
            self.events?.sharing(active: true)
        }
        broadcast.stopped = { [weak self] in self?.stopSharing() }
        let picker = RPSystemBroadcastPickerView(frame: CGRect(x: 0, y: 0, width: 64, height: 64))
        picker.preferredExtension = (Bundle.main.bundleIdentifier ?? "") + ".broadcast"
        picker.showsMicrophoneButton = false
        picker.backgroundColor = .white
        picker.tintColor = .black
        picker.layer.cornerRadius = 16
        picker.accessibilityLabel = "화면 방송 시작"
        return picker
    }

    func cancelPicker() {
        if screen?.active == false { stopSharing() }
    }

    func stopSharing() {
        guard let broadcast = screen else { return }
        screen = nil
        let wasActive = broadcast.active
        broadcast.stop()
        if wasActive && !closed {
            updateCapture()
            events?.sharing(active: false)
        }
    }

    func useSpeakerForVideo() -> Bool {
        AVAudioSession.sharedInstance().currentRoute.outputs.allSatisfy {
            $0.portType == .builtInReceiver || $0.portType == .builtInSpeaker
        }
    }

    func speaker(enabled: Bool) -> Bool { audio.speaker(enabled) }
    func audioDevices() -> [CallAudioDevice] { audio.devices() }
    func selectDevice(id: String) -> Bool { audio.select(id) }

    private var constraints: RTCMediaConstraints {
        RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
    }

    private func connection(_ peer: String, offering: Bool = false) -> RTCPeerConnection? {
        if let current = peers[peer] { return current }
        let config = RTCConfiguration()
        config.iceServers = iceServers
        config.sdpSemantics = .unifiedPlan
        config.bundlePolicy = .maxBundle
        guard !closed, let pc = factory?.peerConnection(with: config, constraints: constraints, delegate: self) else { return nil }
        if listenOnly {
            // When answering, setRemoteDescription provides the media sections.
            if offering {
                let receive = RTCRtpTransceiverInit()
                receive.direction = .recvOnly
                guard pc.addTransceiver(of: .audio, init: receive) != nil,
                      !receiveVideo || pc.addTransceiver(of: .video, init: receive) != nil else {
                    pc.close()
                    return nil
                }
            }
        } else {
            guard let microphoneTrack, pc.add(microphoneTrack, streamIds: ["study"]) != nil else {
                pc.close()
                return nil
            }
            if let camera = tracks[local], pc.add(camera, streamIds: ["study"]) == nil {
                pc.close()
                return nil
            }
        }
        peers[peer] = pc
        return pc
    }

    func offer(peer: String, restart: Bool, completion: IosRtcCompletion) {
        guard let pc = connection(peer, offering: true) else {
            completion.finish(value: nil, error: negotiationError)
            return
        }
        if restart { pc.restartIce() }
        pc.offer(for: constraints) { [weak self] description, error in
            self?.setLocal(peer, pc: pc, description: description, completion: completion)
        }
    }

    func answer(peer: String, offer: String, completion: IosRtcCompletion) {
        guard let pc = connection(peer) else {
            completion.finish(value: nil, error: negotiationError)
            return
        }
        pc.setRemoteDescription(RTCSessionDescription(type: .offer, sdp: offer)) { [weak self] error in
            DispatchQueue.main.async {
                guard let self, self.peers[peer] === pc else { return }
                guard error == nil else {
                    completion.finish(value: nil, error: negotiationError)
                    return
                }
                pc.answer(for: self.constraints) { [weak self] description, error in
                    self?.setLocal(peer, pc: pc, description: description, completion: completion)
                }
            }
        }
    }

    private func setLocal(_ peer: String, pc: RTCPeerConnection, description: RTCSessionDescription?,
                          completion: IosRtcCompletion) {
        DispatchQueue.main.async { [weak self] in
            guard let self, self.peers[peer] === pc else { return }
            guard let description else {
                completion.finish(value: nil, error: negotiationError)
                return
            }
            pc.setLocalDescription(description) { error in
                DispatchQueue.main.async {
                    completion.finish(value: description.sdp, error: error == nil ? nil : negotiationError)
                }
            }
        }
    }

    func receiveAnswer(peer: String, answer: String, completion: IosRtcCompletion) {
        guard let pc = peers[peer] else {
            completion.finish(value: nil, error: negotiationError)
            return
        }
        pc.setRemoteDescription(RTCSessionDescription(type: .answer, sdp: answer)) { error in
            DispatchQueue.main.async {
                completion.finish(value: nil, error: error == nil ? nil : negotiationError)
            }
        }
    }

    func addCandidate(peer: String, candidate: String, mid: String?, line: Int32) {
        peers[peer]?.add(RTCIceCandidate(sdp: candidate, sdpMLineIndex: line, sdpMid: mid)) { _ in }
    }

    func renderer(peer: String?) -> UIView {
        let key = peer ?? local
        let view = RTCMTLVideoView(frame: .zero)
        view.videoContentMode = .scaleAspectFit
        if peer == nil { view.transform = mirror }
        if let old = views[key] { detach(view: old) }
        views[key] = view
        tracks[key]?.add(view)
        refreshPicture()
        return view
    }

    private func refreshPicture() {
        guard !closed, let picture else { return }
        for peer in views.keys.sorted() where peer != local {
            if let view = views[peer], let track = tracks[peer] {
                picture.show(track, from: view)
                return
            }
        }
        picture.close()
    }

    func detach(view: UIView) {
        guard let (peer, renderer) = views.first(where: { $0.value === view }) else { return }
        tracks[peer]?.remove(renderer)
        views.removeValue(forKey: peer)
        refreshPicture()
    }

    func remove(peer: String) {
        if let view = views[peer] { detach(view: view) }
        tracks.removeValue(forKey: peer)
        let pc = peers.removeValue(forKey: peer)
        pc?.delegate = nil
        pc?.close()
    }

    func close() {
        guard !closed else { return }
        closed = true
        stopSharing()
        videoSource = nil
        NotificationCenter.default.removeObserver(self)
        picture?.close()
        picture = nil
        events = nil
        for view in Array(views.values) { detach(view: view) }
        for peer in Array(peers.keys) { remove(peer: peer) }
        capturer?.stopCapture()
        capturer = nil
        tracks.removeAll()
        microphoneTrack = nil
        iceServers.removeAll()
        factory = nil
        if let previousIdleTimer { UIApplication.shared.isIdleTimerDisabled = previousIdleTimer }
        audio.close()
    }
}

extension NativeCallMedia: RTCPeerConnectionDelegate {
    private func dispatch(_ pc: RTCPeerConnection, _ block: @escaping (String) -> Void) {
        DispatchQueue.main.async { [weak self] in
            guard let self, let peer = self.peers.first(where: { $0.value === pc })?.key else { return }
            block(peer)
        }
    }

    func peerConnection(_ pc: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        dispatch(pc) { [weak self] peer in
            self?.events?.ice(peer: peer, candidate: candidate.sdp, mid: candidate.sdpMid, line: candidate.sdpMLineIndex)
        }
    }

    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
        dispatch(pc) { [weak self] peer in
            switch newState {
            case .connected:
                self?.events?.connection(peer: peer, connected: true)
            case .disconnected, .failed:
                self?.events?.connection(peer: peer, connected: false)
            default: break
            }
        }
    }

    func peerConnection(_ pc: RTCPeerConnection, didAdd receiver: RTCRtpReceiver, streams: [RTCMediaStream]) {
        guard let track = receiver.track as? RTCVideoTrack else { return }
        dispatch(pc) { [weak self] peer in
            guard let self else { return }
            if let view = self.views[peer] {
                self.tracks[peer]?.remove(view)
                track.add(view)
            }
            self.tracks[peer] = track
            self.refreshPicture()
        }
    }

    func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCSignalingState) {}
    func peerConnection(_ pc: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    func peerConnection(_ pc: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    func peerConnectionShouldNegotiate(_ pc: RTCPeerConnection) {}
    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCIceConnectionState) {}
    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    func peerConnection(_ pc: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    func peerConnection(_ pc: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
}
