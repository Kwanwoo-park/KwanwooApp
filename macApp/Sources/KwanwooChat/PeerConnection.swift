import Foundation
@preconcurrency import ChatAudio
@preconcurrency import WebRTC

struct IceCandidate: Equatable, Sendable {
    let value: String
    let mid: String?
    let line: Int32
}

enum MediaEvent {
    case ice(String, IceCandidate)
    case connection(String, Bool)
    case video(String, RTCVideoTrack?)
    case sharing(Bool)
    case devices
    case inputFailed
    case warning(String)
}

@MainActor
protocol CallMedia: AnyObject {
    var onEvent: ((MediaEvent) -> Void)? { get set }
    var listenOnly: Bool { get }
    func prepare(video: Bool, servers: [CallServer], listenOnly: Bool) async throws
    func offer(_ peer: String, restart: Bool) async throws -> String
    func answer(_ peer: String, offer: String) async throws -> String
    func receiveAnswer(_ peer: String, sdp: String) async throws
    func addCandidate(_ peer: String, _ ice: IceCandidate)
    func remove(_ peer: String)
    func microphone(_ on: Bool)
    func playback(_ on: Bool)
    var cameras: [CameraChoice] { get }
    var cameraID: String? { get }
    func camera(_ enabled: Bool, device: String?) async throws
    func pauseCamera()
    func shareScreen(systemAudio: Bool)
    func screen(_ enabled: Bool)
    func close()
}

struct CameraChoice: Identifiable, Equatable {
    let id, name: String
}

// One native Unified Plan connection per remote participant. WebRTC invokes
// delegates on its own threads. Deliver events only for the still-open link.
@MainActor
final class PeerConnection: NSObject {
    private static let initialized = RTCInitializeSSL()
    static func factory(audio: CallAudioDevice? = nil) -> RTCPeerConnectionFactory {
        _ = initialized
        if let audio { return audio.makeFactory() }
        return RTCPeerConnectionFactory(encoderFactory: RTCDefaultVideoEncoderFactory(),
                                         decoderFactory: RTCDefaultVideoDecoderFactory())
    }
    private let id: String
    private var pc: RTCPeerConnection?
    private var sender: RTCRtpSender?
    private var audio: RTCAudioTrack?
    private var playAudio: Bool
    private var output: ((MediaEvent) -> Void)?
    private var constraints: RTCMediaConstraints { RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil) }
    private static var failure: ChatError { .rejected(0, "통화 연결 정보를 교환하지 못했습니다.") }

    init(id: String, factory: RTCPeerConnectionFactory, servers: [RTCIceServer],
         microphone: RTCAudioTrack?, video: RTCVideoTrack?, playAudio: Bool,
         receiveOnly: [RTCRtpMediaType] = [], output: @escaping (MediaEvent) -> Void) throws {
        self.id = id
        self.output = output
        self.playAudio = playAudio
        super.init()
        let config = RTCConfiguration()
        config.iceServers = servers
        config.sdpSemantics = .unifiedPlan
        config.bundlePolicy = .maxBundle
        guard let pc = factory.peerConnection(with: config, constraints: constraints, delegate: self) else {
            throw Self.failure
        }
        self.pc = pc
        for type in receiveOnly {
            let options = RTCRtpTransceiverInit()
            options.direction = .recvOnly
            guard pc.addTransceiver(of: type, init: options) != nil else { close(); throw Self.failure }
        }
        if let microphone, pc.add(microphone, streamIds: ["study"]) == nil { close(); throw Self.failure }
        if let video {
            sender = pc.add(video, streamIds: ["study"])
            if sender == nil { close(); throw Self.failure }
        }
    }

    func replaceVideo(_ track: RTCVideoTrack) { sender?.track = track }

    func stopSending() {
        for sender in pc?.senders ?? [] { sender.track = nil }
    }

    func playback(_ enabled: Bool) {
        playAudio = enabled
        audio?.isEnabled = enabled
    }

    func offer(restart: Bool) async throws -> String {
        guard let pc else { throw Self.failure }
        if restart { pc.restartIce() }
        let description = try await pc.offer(for: constraints)
        try Task.checkCancellation()
        guard self.pc === pc else { throw CancellationError() }
        try await pc.setLocalDescription(description)
        return description.sdp
    }

    func answer(_ sdp: String) async throws -> String {
        guard let pc else { throw Self.failure }
        try await pc.setRemoteDescription(RTCSessionDescription(type: .offer, sdp: sdp))
        try Task.checkCancellation()
        guard self.pc === pc else { throw CancellationError() }
        let answer = try await pc.answer(for: constraints)
        guard self.pc === pc else { throw CancellationError() }
        try await pc.setLocalDescription(answer)
        return answer.sdp
    }

    func receiveAnswer(_ sdp: String) async throws {
        guard let pc else { throw Self.failure }
        try await pc.setRemoteDescription(RTCSessionDescription(type: .answer, sdp: sdp))
    }

    func sampleQuality(_ completion: @escaping @MainActor @Sendable (Int32, Double) -> Void) {
        guard let pc else { return }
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
                guard self?.pc != nil else { return }
                completion(delay, loss)
            }
        }
    }

    func add(_ ice: IceCandidate) {
        pc?.add(RTCIceCandidate(sdp: ice.value, sdpMLineIndex: ice.line, sdpMid: ice.mid)) { _ in }
    }

    func close() {
        output = nil
        pc?.delegate = nil
        pc?.close()
        sender = nil
        audio = nil
        pc = nil
    }
}

extension PeerConnection: RTCPeerConnectionDelegate {
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        let ice = IceCandidate(value: candidate.sdp, mid: candidate.sdpMid, line: candidate.sdpMLineIndex)
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.output?(.ice(self.id, ice))
        }
    }
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCPeerConnectionState) {
        guard state == .connected || state == .disconnected || state == .failed else { return }
        let connected = state == .connected
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.output?(.connection(self.id, connected))
        }
    }
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didAdd receiver: RTCRtpReceiver, streams: [RTCMediaStream]) {
        let track = receiver.track
        DispatchQueue.main.async { [weak self] in
            guard let self, self.pc != nil else { return }
            if let video = track as? RTCVideoTrack { self.output?(.video(self.id, video)) }
            if let audio = track as? RTCAudioTrack {
                self.audio = audio
                audio.isEnabled = self.playAudio
            }
        }
    }
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCSignalingState) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    nonisolated func peerConnectionShouldNegotiate(_ pc: RTCPeerConnection) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCIceConnectionState) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCIceGatheringState) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
}
