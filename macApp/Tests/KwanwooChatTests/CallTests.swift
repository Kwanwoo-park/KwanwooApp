import os
import Foundation
import Testing
@testable import KwanwooChat

@MainActor final class FakeCallMedia: CallMedia {
    var onEvent: ((MediaEvent) -> Void)?
    var denied = false
    var listenOnly = false
    var preparedVideo: Bool?
    var gotServers = false
    var offers = [String]()
    var restarts = [String]()
    var answers = [String]()
    var received = [String]()
    var candidates = [IceCandidate]()
    var removed = [String]()
    var micOn = true
    var soundOn = true
    var cameraID: String?
    var cameras = [CameraChoice(id: "front", name: "카메라 1"), CameraChoice(id: "rear", name: "카메라 2")]
    var closeCount = 0

    func prepare(video: Bool, servers: [CallServer], listenOnly: Bool) async throws {
        self.listenOnly = denied || listenOnly
        micOn = !self.listenOnly
        gotServers = servers.first?.urls == ["stun:example.invalid"]
        preparedVideo = video
        if video && !self.listenOnly { cameraID = "front" }
    }
    func offer(_ peer: String, restart: Bool) async throws -> String {
        offers.append(peer)
        if restart { restarts.append(peer) }
        onEvent?(.ice(peer, IceCandidate(value: "test-candidate", mid: "audio", line: 0)))
        return "test-offer"
    }
    func answer(_ peer: String, offer: String) async throws -> String {
        answers.append(peer)
        return "test-answer"
    }
    func receiveAnswer(_ peer: String, sdp: String) async throws { received.append(peer) }
    func addCandidate(_ peer: String, _ ice: IceCandidate) { candidates.append(ice) }
    func remove(_ peer: String) { removed.append(peer) }
    func microphone(_ on: Bool) { micOn = on }
    func playback(_ on: Bool) { soundOn = on }
    func camera(_ enabled: Bool, device: String?) async throws { cameraID = device ?? cameraID }
    func pauseCamera() {}
    func shareScreen(systemAudio: Bool) { screen(true) }
    func screen(_ enabled: Bool) { onEvent?(.sharing(enabled)) }
    func close() { closeCount += 1 }
}

let testInvite = CallSignal(roomId: "g-1", callId: "test-call", type: "CALL", video: true,
                            senderEmail: "peer@example.invalid", senderName: "유나")

func installCallFixtures(_ server: Fixture, incoming: CallSignal? = nil) async throws {
    await server.stub("GET", "/api/chat/rooms/g-1/details", """
        {"roomId":"g-1","name":"스터디 모임","participants":[
        {"me":true,"email":"me@example.invalid","name":"테스터"},
        {"email":"peer@example.invalid","name":"유나"}]}
        """)
    await server.stub("GET", "/api/chat/audio/ice-servers",
                      #"{"iceServers":[{"urls":["stun:example.invalid"]}]}"#)
    if let incoming {
        let json = try JSONEncoder().encode(incoming)
        await server.stub("GET", "/api/chat/audio/incoming", String(decoding: json, as: UTF8.self))
    }
}

private extension Peer {
    var sentCalls: [CallSignal] {
        writes.compactMap { raw in
            guard raw.starts(with: "SEND\ndestination:/api/audio/signal\n") else { return nil }
            var buffer = FrameBuffer()
            try? buffer.append(raw)
            guard let frame = try? buffer.next() else { return nil }
            return try? JSONDecoder().decode(CallSignal.self, from: frame.body)
        }
    }

    func sendCall(_ signal: CallSignal) throws {
        broadcast("calls", String(decoding: try JSONEncoder().encode(signal), as: UTF8.self))
    }
}

@MainActor @Test func outgoingSubscriptionGroupIceAndHangup() async throws {
    let server = Fixture()
    try await installCallFixtures(server)
    let media = FakeCallMedia()
    let calls = CallCenter(api: try await server.session(), makeMedia: { media })
    let rooms = try await calls.api.rooms()
    calls.dial(rooms[0], video: false)
    let call = try #require(calls.session)
    defer { calls.hangUp() }
    try await waitFor { call.started }
    #expect(media.preparedVideo == false && media.gotServers)
    let peer = server.peer
    let frames = await peer.writes
    let sub = try #require(frames.firstIndex { $0.contains("destination:/user/queue/audio-call") })
    let send = try #require(frames.firstIndex { $0.starts(with: "SEND\n") })
    #expect(sub < send)
    let start = try #require(await peer.sentCalls.first)
    #expect(start.type == "CALL" && start.video == false && UUID(uuidString: start.callId) != nil)
    let id = "peer@example.invalid"
    var accept = start.control("ACCEPT")
    accept.senderEmail = id
    try await peer.sendCall(accept)
    try await peer.sendCall(accept)
    try await waitFor { await peer.sentCalls.count == 3 }
    let signals = await peer.sentCalls
    #expect(signals.map(\.type) == ["CALL", "OFFER", "ICE_CANDIDATE"])
    #expect(signals[1].targetEmail == id && signals[1].sdp == "test-offer")
    #expect(signals[2].video == nil && signals[2].sdp == nil && signals[2].candidate == "test-candidate")
    var ice = start.control("ICE_CANDIDATE")
    ice.senderEmail = id
    ice.candidate = "remote"
    await call.receive(ice)
    #expect(media.candidates.isEmpty)
    var answer = start.control("ANSWER", sdp: "test-answer")
    answer.senderEmail = id
    await call.receive(answer)
    await call.receive(answer)
    #expect(media.offers == [id] && media.received == [id])
    #expect(media.candidates.map(\.value) == ["remote"])
    media.onEvent?(.connection(id, true))
    #expect(call.connected)
    call.toggleMic()
    call.togglePlayback()
    #expect(!media.micOn && !media.soundOn)
    call.compact = true
    calls.dial(rooms[1], video: true)
    #expect(calls.session === call)
    calls.hangUp()
    try await waitFor { await peer.sentCalls.last?.type == "HANGUP" }
    #expect(media.closeCount == 1 && calls.session == nil)
}

@MainActor @Test func incomingVideoChecksInvitationAndGroupRecovery() async throws {
    let server = Fixture()
    try await installCallFixtures(server, incoming: testInvite)
    let media = FakeCallMedia()
    let calls = CallCenter(api: try await server.session(), makeMedia: { media })
    _ = await calls.checkIncoming()
    #expect(calls.incoming == testInvite && media.preparedVideo == nil)
    calls.accept(title: "스터디")
    defer { calls.hangUp() }
    let call = try #require(calls.session)
    try await waitFor { call.started }
    let first = try #require(await server.peer.sentCalls.first)
    #expect(first.type == "ACCEPT" && first.callId == testInvite.callId && first.video == true)
    #expect(first.senderEmail == nil && media.preparedVideo == true)
    #expect(await server.requests.last?.url?.query == "roomId=g-1")
    await call.receive(first.control("ACCEPTED"))
    var offer = first.control("OFFER", sdp: "sdp")
    offer.senderEmail = "a"
    await call.receive(offer)
    var join = first.control("ACCEPT")
    join.senderEmail = "b"
    await call.receive(join)
    var answer = first.control("ANSWER", sdp: "sdp")
    answer.senderEmail = "b"
    await call.receive(answer)
    #expect(media.answers == ["a"] && media.offers == ["b"])
    media.onEvent?(.connection("a", true))
    media.onEvent?(.connection("b", true))
    await call.camera(true, device: "rear")
    #expect(call.cameraID == "rear")
    call.toggleShare()
    #expect(call.sharing && !call.cameraOn && call.micOn)
    call.toggleShare()
    #expect(!call.cameraOn && !call.sharing)
    media.onEvent?(.connection("a", false))
    media.onEvent?(.connection("b", false))
    try await waitFor { !media.restarts.isEmpty }
    #expect(media.restarts == ["b"])
    media.onEvent?(.connection("b", true))
    for _ in 0..<12 { call.tick() }
    #expect(media.removed == ["a"] && call.connected && call.ended == nil)
    await call.receive(CallSignal(roomId: "d-2", callId: first.callId, type: "HANGUP"))
    #expect(call.ended == nil)
    try await server.peer.sendCall(first.control("ADMIN_TERMINATED"))
    try await waitFor { call.ended != nil }
    #expect(media.closeCount == 1)
    #expect(await server.peer.sentCalls.allSatisfy { $0.type != "HANGUP" })
}

@MainActor @Test func staleInvitationCannotJoinOrEndAnotherSession() async throws {
    let server = Fixture()
    try await installCallFixtures(server)
    let media = FakeCallMedia()
    let calls = CallCenter(api: try await server.session(), makeMedia: { media })
    calls.receive(testInvite)
    calls.accept(title: "스터디")
    let session = try #require(calls.session)
    try await waitFor { session.ended != nil }
    #expect(await server.peer.sentCalls.isEmpty)
    #expect(media.closeCount == 1)
}

@MainActor @Test func listenOnlyAcceptsVideoWithoutSendingMedia() async throws {
    for explicit in [false, true] {
        let server = Fixture()
        try await installCallFixtures(server, incoming: testInvite)
        let media = FakeCallMedia()
        media.denied = !explicit
        let calls = CallCenter(api: try await server.session(), makeMedia: { media })
        calls.receive(testInvite)
        calls.accept(title: "스터디", listenOnly: explicit)
        defer { calls.hangUp() }
        let call = try #require(calls.session)
        try await waitFor { call.started }
        let start = try #require(await server.peer.sentCalls.first)
        #expect(start.type == "ACCEPT" && start.video == true && media.listenOnly)
        call.toggleMic()
        await call.camera(true)
        #expect(call.listenOnly && !call.micOn && !call.cameraOn && media.soundOn)
        #expect(!media.micOn && media.cameraID == nil)
    }
}

@MainActor @Test func incomingChatSubscriptionRejectAndSharedPreference() async throws {
    let server = Fixture()
    let api = try await server.session()
    let inbox = Inbox(api: api)
    let listener = Task { await inbox.listen() }
    defer { listener.cancel() }
    try await waitFor { inbox.channel != nil }
    #expect(await server.peer.writes.contains { $0.contains("destination:/user/queue/audio-call") })
    try await server.peer.sendCall(testInvite)
    try await waitFor { inbox.calls.incoming != nil }
    #expect(inbox.calls.session == nil)
    #expect(inbox.active == nil)
    await server.stub("POST", "/api/chat/audio/test-call/reject", #"{"result":1}"#)
    await inbox.calls.decline()
    #expect(await server.requests.last?.url?.path == "/api/chat/audio/test-call/reject")
    inbox.calls.receive(testInvite)
    #expect(inbox.calls.incoming == nil)
    await inbox.calls.preferences()
    #expect(inbox.calls.alertsAllowed == true)
    await server.stub("PATCH", "/api/chat/audio/preference", #"{"enabled":false}"#)
    await inbox.calls.preferences(false)
    let write = try #require(await server.requests.last)
    #expect(try write.payload()["enabled"] as? Bool == false)
    #expect(inbox.calls.alertsAllowed == false)
}

@MainActor @Test func ringingTimeoutAndGroupKeepAlive() async throws {
    for joined in [true, false] {
        let server = Fixture()
        try await installCallFixtures(server)
        let media = FakeCallMedia()
        let calls = CallCenter(api: try await server.session(), makeMedia: { media })
        let rooms = try await calls.api.rooms()
        calls.dial(rooms[0], video: false)
        let call = try #require(calls.session)
        try await waitFor { call.started }
        if joined { await call.receive(call.start.control("ACCEPTED")) }
        for _ in 0..<30 { call.tick() }
        if joined {
            try await waitFor { await server.peer.sentCalls.last?.type == "KEEP_ALIVE" }
            #expect(call.ended == nil)
            for _ in 0..<30 { call.tick() }
        }
        #expect(call.ended != nil)
        try await waitFor { await server.peer.sentCalls.last?.type == "HANGUP" }
        #expect(media.closeCount == 1)
        calls.hangUp()
    }
}

@MainActor @Test func websocketBudgetAndLimitNotification() async throws {
    let window = SendWindow()
    let start = ContinuousClock.now
    for _ in 0..<5 { #expect(window.delay(at: start) == .zero) }
    #expect(window.delay(at: start) == .milliseconds(1010))
    for index in 1..<24 {
        for _ in 0..<5 { #expect(window.delay(at: start + .milliseconds(index * 1010)) == .zero) }
    }
    #expect(window.delay(at: start + .seconds(25)) == .milliseconds(35050))
    #expect(window.delay(at: start + .seconds(61)) == .zero)

    let server = Fixture()
    try await installCallFixtures(server)
    let calls = CallCenter(api: try await server.session(), makeMedia: { FakeCallMedia() })
    let rooms = try await calls.api.rooms()
    calls.dial(rooms[0], video: true)
    let call = try #require(calls.session)
    try await waitFor { call.started }
    await server.peer.broadcast("limits", #"{"destination":"/api/audio/signal","retryAfter":"2","message":"잠시 기다려 주세요."}"#)
    try await waitFor { call.ended != nil }
    #expect(call.ended == "잠시 기다려 주세요.")
    #expect(calls.window.delay(at: .now) > .zero)
}

@MainActor @Test func badIceOrSingleParticipantNeverRequestsDevices() async throws {
    let server = Fixture()
    try await installCallFixtures(server)
    let media = FakeCallMedia()
    let calls = CallCenter(api: try await server.session(), makeMedia: { media })
    let rooms = try await calls.api.rooms()
    await server.stub("GET", "/api/chat/audio/ice-servers", #"{"iceServers":[{"urls":[]}]}"#)
    calls.dial(rooms[0], video: false)
    try await waitFor { calls.session?.ended != nil }
    #expect(media.preparedVideo == nil && media.closeCount == 1)
    calls.hangUp()
    await server.stub("GET", "/api/chat/rooms/g-1/details",
                      #"{"roomId":"g-1","participants":[{"email":"me@example.invalid"}]}"#)
    calls.dial(rooms[0], video: true)
    try await waitFor { calls.session?.ended != nil }
    #expect(media.preparedVideo == nil && media.closeCount == 2)
    #expect(await server.peer.writes.isEmpty)
}

private final class ResumableTransport: Transport, Sendable {
    let server = Fixture()
    let sockets = [Peer(), Peer()]
    private let next = OSAllocatedUnfairLock(initialState: 0)
    nonisolated func open(_ request: URLRequest) -> any Socket {
        let index = next.withLock { index in defer { index += 1 }; return index }
        return sockets[min(index, 1)]
    }
    func fetch(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) { try await server.fetch(request) }
}

@MainActor private func simulatePeer(_ call: CallSession, media: FakeCallMedia, id: String = "other") async {
    var accepted = call.start.control("ACCEPT")
    accepted.senderEmail = id
    await call.receive(accepted)
    var answered = call.start.control("ANSWER", sdp: "test")
    answered.senderEmail = id
    await call.receive(answered)
    media.onEvent?(.connection(id, true))
}

@MainActor @Test func socketRecoveryReusesMediaAndDoesNotDialTwice() async throws {
    let transport = ResumableTransport()
    try await installCallFixtures(transport.server)
    let api = try await ChatAPI.login(email: "me@example.invalid", password: "test", transport: transport)
    let media = FakeCallMedia()
    let center = CallCenter(api: api, makeMedia: { media })
    center.dial(try await api.rooms()[0], video: false)
    defer { center.hangUp() }
    let call = try #require(center.session)
    try await waitFor { call.started }
    await simulatePeer(call, media: media)
    call.toggleMic()
    let old = transport.sockets[0], replacement = transport.sockets[1]
    old.close()
    try await waitFor { await replacement.sentCalls.first?.type == "RESUME" }
    let attempt = try #require(await replacement.sentCalls.first)
    #expect(attempt.callId == call.start.callId && attempt.resumeKey == call.start.resumeKey)
    #expect(attempt.resumeKey?.count == 64)
    #expect(call.start.control("OFFER").resumeKey == nil)
    var resumed = attempt.control("RESUMED")
    resumed.joined = [.init(email: "other", name: "상대")]
    try await replacement.sendCall(resumed)
    try await waitFor { call.recoveryStarted == nil }
    #expect(call.connected && !call.micOn && media.closeCount == 0)
    #expect(await replacement.sentCalls.allSatisfy { $0.type != "CALL" && $0.type != "ACCEPT" })
    replacement.close()
    try await waitFor { call.recoveryStarted != nil }
    for _ in 0..<8 { call.tick() }
    #expect(call.ended != nil && media.closeCount == 1)
}

@MainActor @Test func orphanedGroupPausesAndExpiresButAllowsLateJoin() async throws {
    for late in [true, false] {
        let server = Fixture()
        try await installCallFixtures(server)
        let media = FakeCallMedia()
        let center = CallCenter(api: try await server.session(), makeMedia: { media })
        center.dial(try await center.api.rooms()[0], video: true)
        defer { center.hangUp() }
        let call = try #require(center.session)
        try await waitFor { call.started }
        await simulatePeer(call, media: media)
        call.toggleShare()
        #expect(call.sharing)
        var left = call.start.control("PARTICIPANT_LEFT")
        left.senderEmail = "other"
        await call.receive(left)
        #expect(!call.sharing && !call.cameraOn && !media.micOn && call.waitingAlone)
        if late { await simulatePeer(call, media: media, id: "late") }
        for _ in 0..<90 { call.tick() }
        if late {
            #expect(call.connected && !call.waitingAlone && !call.micOn && !call.sharing)
        } else {
            #expect(call.ended != nil && media.closeCount == 1 && !call.ready)
            #expect(center.history.first?.outcome == .outgoing)
        }
    }
}

@MainActor @Test func validInvitationReturnsAfter503AndCanBeAnswered() async throws {
    let server = Fixture()
    try await installCallFixtures(server, incoming: testInvite)
    await server.stub("GET", "/api/chat/audio/ice-servers", "{}", status: 503)
    let center = CallCenter(api: try await server.session(), makeMedia: { FakeCallMedia() })
    center.receive(testInvite)
    center.accept(title: "모임")
    defer { center.hangUp() }
    try await waitFor { center.incoming == testInvite && center.session == nil }
    #expect(await server.peer.sentCalls.isEmpty)
    try await installCallFixtures(server, incoming: testInvite)
    center.accept(title: "모임")
    try await waitFor { center.session?.started == true }
    #expect(await server.peer.sentCalls.first?.type == "ACCEPT")
}

@MainActor @Test func lockAndDeviceRemovalDoNotSilentlyResumeCapture() async throws {
    let server = Fixture()
    try await installCallFixtures(server)
    let media = FakeCallMedia()
    let center = CallCenter(api: try await server.session(), makeMedia: { media })
    center.dial(try await center.api.rooms()[0], video: true)
    defer { center.hangUp() }
    let call = try #require(center.session)
    try await waitFor { call.started }
    await simulatePeer(call, media: media)
    media.cameras.removeFirst()
    media.onEvent?(.devices)
    #expect(!call.cameraOn && call.cameras.count == 1)
    await call.camera(true, device: "rear")
    #expect(call.cameraOn)
    call.systemAudio = true
    call.toggleShare()
    center.privacy(true)
    call.toggleMic()
    await call.camera(true)
    call.toggleShare()
    #expect(!call.sharing && !call.cameraOn && !call.systemAudio && !call.micOn)
    center.privacy(false)
    #expect(!call.cameraOn && !media.micOn && call.connected)
}

@MainActor @Test func callLogDeduplicatesAndRedialUsesFreshIdentity() async throws {
    let server = Fixture()
    try await installCallFixtures(server)
    let center = CallCenter(api: try await server.session(), makeMedia: { FakeCallMedia() })
    center.receive(testInvite)
    center.receive(testInvite.control("HANGUP"))
    center.receive(testInvite.control("HANGUP"))
    #expect(center.history.count == 1 && center.unseen == 1 && center.history.first?.outcome == .missed)
    center.dial(try await center.api.rooms()[0], video: false)
    defer { center.hangUp() }
    let call = try #require(center.session)
    call.finish("연결 실패")
    center.redial()
    #expect(center.session?.start.callId != call.start.callId)
    #expect(center.session?.start.roomId == call.start.roomId)
    #expect(center.session?.start.resumeKey != call.start.resumeKey)
    center.clearHistory()
    #expect(center.history.isEmpty && center.unseen == 0)
}
