import Foundation
import Observation
@preconcurrency import WebRTC

struct CallPeer: Identifiable {
    enum State: String {
        case connecting = "연결 중", connected = "통화 중", recovering = "다시 연결 중"
        case rejected = "거절", left = "나감", failed = "연결 실패"
    }
    let id, name: String
    var state: State
    var since: Int
    var active: Bool { [.connecting, .connected, .recovering].contains(state) }
}

@MainActor @Observable
final class CallSession {
    let start: CallSignal
    private let api: ChatAPI
    private let media: any CallMedia
    @ObservationIgnored private var socket: CallSocket
    private let window: SendWindow
    @ObservationIgnored private var activity: NSObjectProtocol?
    @ObservationIgnored var onFinish: ((CallSession) -> Void)?
    private(set) var recoveryStarted: Int?
    private(set) var retryInvitation = false
    private(set) var locked = false
    private(set) var waitingAlone = false
    private(set) var floating = false
    private var mediaDeclined = false
    private let panel = FloatingCall()
    let audio = AudioRoutes()
    var systemAudio = false
    let title: String
    struct Quality: Codable {
        let rttMs: Int32
        let lossPercent: Double
    }
    private(set) var quality: Quality?
    private(set) var savingQuality = false
    var mediaEvents = false
    var peerMedia = [String: String]()
    private var previousMedia = ""
    private(set) var peers = [String: CallPeer]()
    private(set) var videos = [String: RTCVideoTrack]()
    private(set) var ready = false
    private(set) var started = false
    private(set) var joined = false
    private(set) var ended: String?
    private(set) var listenOnly: Bool
    private(set) var micOn = false
    private(set) var playbackOn = true
    private(set) var cameraOn = false
    private(set) var cameraBusy = false
    private(set) var sharing = false
    private(set) var choosingScreen = false
    private(set) var cameraID: String?
    private(set) var seconds = 0
    private(set) var connectedAt: Int?
    var warning: String?
    var compact = false
    var video: Bool { start.video == true }
    var connected: Bool { peers.values.contains { $0.state == .connected } }
    private(set) var cameras = [CameraChoice]()
    var elapsed: String {
        let time = seconds - (connectedAt ?? seconds)
        return String(format: "%d:%02d", time / 60, time % 60)
    }
    var status: String {
        if let ended { return ended }
        if !ready { return "통화 준비 중" }
        if !started { return "통화 서버에 연결 중" }
        if recoveryStarted != nil { return "통화 서버에 다시 연결 중…" }
        if waitingAlone { return "다른 참여자를 기다리는 중" }
        if connected { return "통화 중  " + elapsed }
        if peers.values.contains(where: { $0.state == .recovering }) { return "다시 연결 중" }
        return joined || start.type == "ACCEPT" ? "참여자 연결 중" : "상대방 응답 대기 중"
    }

    @ObservationIgnored private var job: Task<Void, Never>?
    @ObservationIgnored private var timer: Task<Void, Never>?
    @ObservationIgnored private var offerers = Set<String>()
    @ObservationIgnored private var remoteReady = Set<String>()
    @ObservationIgnored private var localReady = Set<String>()
    @ObservationIgnored private var remoteIce = [String: [IceCandidate]]()
    @ObservationIgnored private var localIce = [String: [IceCandidate]]()
    @ObservationIgnored private var negotiating = [String: Int]()

    init(start: CallSignal, title: String, api: ChatAPI, window: SendWindow, media: any CallMedia,
         listenOnly: Bool = false) {
        var start = start
        start.resumeKey = (UUID().uuidString + UUID().uuidString).replacingOccurrences(of: "-", with: "").lowercased()
        self.start = start
        self.window = window
        self.title = title
        self.api = api
        self.media = media
        self.listenOnly = listenOnly
        socket = CallSocket(api: api, start: start, window: window)
    }

    func run(expired: @escaping () -> Void) {
        guard job == nil, ended == nil else { return }
        media.onEvent = { [weak self] in self?.handle($0) }
        job = Task { [self] in
            do {
                try await api.validateCallRoom(start.roomId)
                let servers = try await api.callServers()
                try Task.checkCancellation()
                do {
                    try await media.prepare(video: video, servers: servers, listenOnly: listenOnly)
                    if media.listenOnly && !listenOnly {
                        warning = "입력 장치를 사용할 수 없어 듣기만 모드로 참여합니다."
                        listenOnly = true
                    }
                } catch {
                    if start.type == "ACCEPT", !Task.isCancelled {
                        mediaDeclined = true
                        Task { [api, start] in try? await api.rejectCall(start.callId) }
                    }
                    throw error
                }
                try Task.checkCancellation()
                guard !locked else { throw CancellationError() }
                ready = true
                activity = ProcessInfo.processInfo.beginActivity(options: [.idleSystemSleepDisabled, .userInitiated],
                                                                reason: "Kwanwoo Chat 통화")
                if let native = media as? NativeCallMedia { audio.attach(native) }
                micOn = !listenOnly
                cameraOn = video && !listenOnly
                if cameraOn { cameras = media.cameras }
                cameraID = media.cameraID
                timer = Task { [weak self] in
                    while !Task.isCancelled {
                        do { try await Task.sleep(for: .seconds(1)) } catch { return }
                        guard let self else { return }
                        self.tick()
                    }
                }
                try await connect()
            } catch {
                guard ended == nil, !Task.isCancelled else { return }
                if case ChatError.expired = error { expired() }
                retryInvitation = start.type == "ACCEPT" && !started && !mediaDeclined
                finish(error is ChatError ? errorText(error) : "통화 서버와 연결이 끊어졌습니다.")
            }
        }
    }

    // The server allows a brief, authenticated socket handover for an
    // established call. Never resend CALL or ACCEPT when recovering.
    private func connect() async throws {
        while ended == nil {
            do {
                try await socket.connect {
                    if !started { started = true; seconds = 0 }
                } receive: { signal in
                    await self.receive(signal)
                }
                return
            } catch {
                guard ended == nil, connectedAt != nil, !Task.isCancelled else { throw error }
                if case ChatError.expired = error { throw error }
                if case ChatError.rejected(let status, _, _) = error, status < 500 { throw error }
                socket.close(notify: false)
                if recoveryStarted == nil { recoveryStarted = seconds }
                try await Task.sleep(for: .milliseconds(750))
                guard ended == nil else { return }
                var resume = start.control("RESUME")
                resume.resumeKey = start.resumeKey
                socket = CallSocket(api: api, start: resume, window: window)
            }
        }
    }

    private func resumed(_ joined: [CallSignal.Participant]) async {
        guard recoveryStarted != nil else { return }
        recoveryStarted = nil
        let ids = Set(joined.map(\.email))
        for peer in Array(peers.values) where peer.active && !ids.contains(peer.id) {
            remove(peer.id, .left)
        }
        for peer in joined where peer.email != api.member.email {
            let id = peer.email
            if peers[id] == nil {
                var accepted = start.control("ACCEPT")
                accepted.senderEmail = id
                accepted.senderName = peer.name
                await receive(accepted)
            } else if peers[id]?.state == .recovering, offerers.contains(id) {
                await negotiate(id, command: "OFFER", restart: true)
            }
        }
    }

    func showPanel() {
        guard ended == nil, !locked else { return }
        floating = true
        compact = true
        panel.show(self)
    }

    func hidePanel() {
        floating = false
        panel.hide()
    }

    func pauseForPrivacy() {
        guard ended == nil else { return }
        locked = true
        hidePanel()
        guard ready else { finish("화면 잠금으로 통화 준비를 중단했습니다."); return }
        pauseDevices("화면 잠금으로 전송을 중단했습니다. 잠금 해제 후 직접 다시 켜 주세요.")
    }

    func unlock() { locked = false }

    private func pauseDevices(_ message: String) {
        guard !listenOnly else { return }
        media.microphone(false)
        micOn = false
        media.screen(false)
        media.pauseCamera()
        cameraOn = false
        videos[""] = nil
        systemAudio = false
        warning = message
    }

    func refreshCameras() {
        guard ready, video else { return }
        cameras = media.cameras
        if cameraOn, let cameraID, !cameras.contains(where: { $0.id == cameraID }) {
            media.pauseCamera()
            cameraOn = false
            videos[""] = nil
            warning = "카메라 연결이 끊어졌습니다. 사용할 카메라를 선택해 주세요."
        }
    }

    func finish(_ reason: String = "통화를 종료했습니다.", notify: Bool = true) {
        guard ended == nil else { return }
        ended = reason
        ready = false
        compact = false
        hidePanel()
        if let activity { ProcessInfo.processInfo.endActivity(activity); self.activity = nil }
        audio.detach()
        timer?.cancel()
        timer = nil
        if !started { job?.cancel() }
        job = nil
        socket.close(notify: notify)
        media.onEvent = nil
        media.close()
        videos.removeAll()
        cameraOn = false
        choosingScreen = false
        sharing = false
        micOn = false
        localIce.removeAll()
        remoteIce.removeAll()
        negotiating.removeAll()
        onFinish?(self)
        onFinish = nil
    }

    func toggleMic() {
        guard ready, !listenOnly, !locked, !waitingAlone else { return }
        micOn.toggle()
        if micOn { warning = nil }
        media.microphone(micOn)
    }

    func togglePlayback() {
        guard ready else { return }
        playbackOn.toggle()
        media.playback(playbackOn)
    }

    func camera(_ enabled: Bool, device: String? = nil) async {
        guard video, ready, !listenOnly, !locked, !waitingAlone, !cameraBusy, !sharing, !choosingScreen else { return }
        cameraBusy = true
        defer { cameraBusy = false }
        do {
            try await media.camera(enabled, device: device)
            guard ready, !listenOnly, !locked, !waitingAlone else { media.pauseCamera(); return }
            cameraID = media.cameraID
            cameras = media.cameras
            cameraOn = enabled
            warning = nil
        } catch {
            if ready {
                cameras = media.cameras
                cameraOn = videos[""] != nil
                warning = errorText(error)
            }
        }
    }

    func toggleShare() {
        guard video, ready, !listenOnly, !cameraBusy else { return }
        if sharing || choosingScreen { media.screen(false) }
        else if connected && !locked {
            choosingScreen = true
            media.shareScreen(systemAudio: systemAudio)
        }
    }

    func recordQuality(_ sample: Quality) async throws {
        guard !locked, ready, joined, ended == nil, mediaEvents, !savingQuality else {
            throw ChatError.rejected(409, "현재 통화 품질을 기록할 수 없습니다.")
        }
        savingQuality = true
        defer { savingQuality = false }
        _ = try await api.request("/api/chat/client/calls/" + api.key(start.callId), method: "PATCH",
                                  json: JSONEncoder().encode(sample))
    }

    func tick() {
        guard ended == nil else { return }
        seconds += 1
        guard started else {
            if seconds >= 30 { finish("통화 서버에 연결하지 못했습니다.") }
            return
        }
        if let since = recoveryStarted {
            if seconds - since >= 8 { finish("통화 연결을 복구하지 못했습니다.") }
            return
        }
        if waitingAlone && seconds >= 45 && !peers.values.contains(where: \.active) {
            finish("다른 참여자가 없어 통화를 종료했습니다.")
            return
        }
        if connectedAt == nil, seconds >= (joined ? 60 : 30) {
            finish(joined || start.type == "ACCEPT" ? "참여자와 연결하지 못했습니다." : "상대방이 응답하지 않았습니다.")
            return
        }
        if seconds % 25 == 0 { socket.ping() }
        if joined && mediaEvents {
            if seconds % 15 == 0, let native = media as? NativeCallMedia {
                native.sampleQuality { [weak self] rtt, loss in
                    guard let self, ended == nil else { return }
                    guard (0...60_000).contains(rtt), (0...100).contains(loss) else { return }
                    quality = Quality(rttMs: rtt, lossPercent: loss)
                }
            }
            let flags = (micOn ? "1" : "0") + (cameraOn ? "1" : "0") + (sharing ? "1" : "0")
            if flags != previousMedia || seconds % 15 == 0 {
                previousMedia = flags
                var state = start.control("MEDIA")
                state.sdp = flags
                socket.send(state)
            }
        }
        if joined && seconds % 30 == 0 { socket.send(start.control("KEEP_ALIVE")) }
        for peer in Array(peers.values) where peer.active {
            if let since = negotiating[peer.id], seconds - since >= 10 { remove(peer.id, .failed); continue }
            let elapsed = seconds - peer.since
            if (peer.state == .recovering && elapsed >= 12) || (peer.state == .connecting && elapsed >= 30) {
                remove(peer.id, .failed)
            }
        }
    }

    private func update(_ id: String, _ state: CallPeer.State) {
        peers[id]?.state = state
        peers[id]?.since = seconds
    }

    private func remove(_ id: String, _ state: CallPeer.State, replacing: Bool = false) {
        update(id, state)
        remoteReady.remove(id)
        localReady.remove(id)
        offerers.remove(id)
        negotiating[id] = nil
        localIce[id] = nil
        remoteIce[id] = nil
        videos[id] = nil
        media.remove(id)
        peerMedia[id] = nil
        if replacing { return }
        guard !peers.values.contains(where: \.active) else { return }
        if state == .failed {
            finish("참여자와 연결하지 못했습니다.")
        } else if connectedAt != nil {
            // An invitation can still be valid for up to 45s from ringing.
            if seconds >= 45 { finish("다른 참여자가 없어 통화를 종료했습니다."); return }
            waitingAlone = true
            pauseDevices("혼자 남아 마이크와 영상을 껐습니다. 상대가 들어오면 직접 다시 켜 주세요.")
        }
    }

    private func sendIce(_ id: String, _ ice: IceCandidate) {
        var signal = start.control("ICE_CANDIDATE", to: id)
        signal.candidate = ice.value
        signal.sdpMid = ice.mid
        signal.sdpMLineIndex = ice.line
        socket.send(signal)
    }

    private func handle(_ event: MediaEvent) {
        guard ended == nil else { return }
        switch event {
        case .devices: refreshCameras()
        case .inputFailed:
            pauseDevices("마이크를 시작하지 못해 듣기만 모드로 전환했습니다.")
            listenOnly = true
        case .video(let id, let track):
            if id.isEmpty || peers[id]?.active == true { videos[id] = track }
        case .sharing(let enabled):
            choosingScreen = false
            sharing = enabled
            if !enabled { systemAudio = false }
            if enabled { cameraOn = false }
        case .warning(let message): warning = message
        case .ice(let id, let ice):
            guard peers[id]?.active == true else { return }
            if localReady.contains(id) { sendIce(id, ice) }
            else if (localIce[id]?.count ?? 0) < 128 { localIce[id, default: []].append(ice) }
        case .connection(let id, let connected):
            guard let peer = peers[id], peer.active else { return }
            if connected {
                waitingAlone = false
                update(id, .connected)
                if connectedAt == nil { connectedAt = seconds }
            } else if peer.state != .recovering {
                update(id, .recovering)
                // Only the participant that originally offered restarts ICE.
                if recoveryStarted == nil, offerers.contains(id), remoteReady.contains(id), negotiating[id] == nil {
                    Task { [weak self] in
                        guard let self, self.peers[id]?.state == .recovering else { return }
                        await self.negotiate(id, command: "OFFER", restart: true)
                    }
                }
            }
        }
    }

    // Hold candidates until the corresponding description is installed. The
    // native delegate can emit the first candidate before setLocal returns.
    private func negotiate(_ id: String, command: String, sdp: String = "", restart: Bool = false) async {
        guard ended == nil, peers[id]?.active == true, negotiating[id] == nil else { return }
        negotiating[id] = seconds
        defer { negotiating[id] = nil }
        do {
            if command == "REMOTE_ANSWER" {
                try await media.receiveAnswer(id, sdp: sdp)
            } else {
                localReady.remove(id)
                remoteReady.remove(id)
                let local: String
                if command == "OFFER" { local = try await media.offer(id, restart: restart) }
                else { local = try await media.answer(id, offer: sdp) }
                guard ended == nil, peers[id]?.active == true else { return }
                socket.send(start.control(command, to: id, sdp: local))
                localReady.insert(id)
                for ice in localIce.removeValue(forKey: id) ?? [] { sendIce(id, ice) }
                if command == "OFFER" { return }
            }
            guard ended == nil, peers[id]?.active == true else { return }
            remoteReady.insert(id)
            for ice in remoteIce.removeValue(forKey: id) ?? [] { media.addCandidate(id, ice) }
        } catch {
            if ended == nil, peers[id]?.active == true { remove(id, .failed) }
        }
    }

    func receive(_ signal: CallSignal) async {
        guard ended == nil, start.matches(signal) else { return }
        if signal.type == "TRANSFERRED" { finish("다른 기기에서 통화를 이어받았습니다.", notify: false); return }
        if let reason = signal.terminalReason { finish(reason, notify: false); return }
        if let message = signal.error?.nonempty {
            warning = message
            if let id = signal.targetEmail, peers[id]?.active == true { remove(id, .failed) }
            return
        }
        if signal.type == "RESUMED", let joined = signal.joined { await resumed(joined); return }
        if signal.type == "ACCEPTED" { joined = true; return }
        guard let id = signal.senderEmail?.nonempty, id != api.member.email,
              peers[id]?.active != false || ["REPLACED", "REJOIN"].contains(signal.type),
              signal.targetEmail == nil || signal.targetEmail == api.member.email else { return }
        if signal.type == "MEDIA", let state = signal.sdp, state.count == 3 {
            peerMedia[id] = [state.first == "0" ? "음소거" : "마이크 켬",
                             state.last == "1" ? "화면 공유" : state.dropFirst().first == "1" ? "영상" : ""]
                .filter { !$0.isEmpty }.joined(separator: " · ")
            return
        }
        if ["REPLACED", "REJOIN"].contains(signal.type) {
            remove(id, .left, replacing: true)
            peers[id] = nil
        }
        let existing = peers[id]
        let peer = existing ?? CallPeer(id: id, name: signal.caller, state: .connecting, since: seconds)
        switch signal.type {
        case "PARTICIPANT_LEFT", "PARTICIPANT_REJECTED":
            peers[id] = peer
            remove(id, signal.type == "PARTICIPANT_LEFT" ? .left : .rejected)
        case "ACCEPT", "REPLACED", "REJOIN":
            previousMedia = ""
            guard existing == nil else { return }
            joined = true
            peers[id] = peer
            offerers.insert(id)
            await negotiate(id, command: "OFFER")
        case "OFFER":
            guard !offerers.contains(id), let sdp = signal.sdp, !sdp.trimmed.isEmpty else { return }
            joined = true
            peers[id] = peer
            await negotiate(id, command: "ANSWER", sdp: sdp)
        case "ANSWER":
            guard offerers.contains(id), !remoteReady.contains(id), let sdp = signal.sdp, !sdp.trimmed.isEmpty else { return }
            await negotiate(id, command: "REMOTE_ANSWER", sdp: sdp)
        case "ICE_CANDIDATE":
            guard let raw = signal.candidate?.nonempty, (signal.sdpMLineIndex ?? 0) >= 0 else { return }
            let ice = IceCandidate(value: raw, mid: signal.sdpMid, line: signal.sdpMLineIndex ?? 0)
            if remoteReady.contains(id) { media.addCandidate(id, ice) }
            else if (remoteIce[id]?.count ?? 0) < 128 { remoteIce[id, default: []].append(ice) }
        default: break
        }
    }
}
