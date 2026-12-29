import Foundation
import Observation

// Owned by the signed-in workspace, independent of the selected conversation.
@MainActor @Observable
final class CallCenter {
    let api: ChatAPI
    let window = SendWindow()
    private let makeMedia: () -> any CallMedia
    private(set) var session: CallSession?
    private(set) var incoming: CallSignal?
    private(set) var history: [CallRecord] = []
    var unseen = 0
    weak var offline: Offline?
    private(set) var locked = false
    private(set) var rejecting = false
    private(set) var expired = false
    private(set) var alertsAllowed: Bool?
    private(set) var settingBusy = false
    var problem: String?
    var preferenceError: String?
    @ObservationIgnored private var lastCall: String?
    @ObservationIgnored private var revision = 0
    @ObservationIgnored private var receivedAt = ContinuousClock.now

    init(api: ChatAPI, makeMedia: @escaping () -> any CallMedia = { NativeCallMedia() }) {
        self.api = api
        self.makeMedia = makeMedia
    }

    func restoreHistory() {
        guard let store = offline?.store else { return }
        let existing = Set(history.map(\.id))
        history += store.callRecords().filter { !existing.contains($0.id) }
        history = Array(history.prefix(100))
    }

    func pruneHistory(_ rooms: Set<String>) {
        guard history.contains(where: { !rooms.contains($0.room) }) else { return }
        history.removeAll { !rooms.contains($0.room) }
        unseen = min(unseen, history.filter { $0.outcome == .missed }.count)
        offline?.store?.saveCalls(history)
    }

    func clearHistory() {
        unseen = 0
        history.removeAll()
        offline?.store?.saveCalls(history)
    }

    func record(_ record: CallRecord) {
        if record.outcome == .missed && !history.contains(where: { $0.id == record.id }) { unseen += 1 }
        history.removeAll { $0.id == record.id }
        history.insert(record, at: 0)
        history = Array(history.prefix(100))
        offline?.store?.saveCalls(history)
    }

    func privacy(_ hidden: Bool) {
        locked = hidden
        if hidden { session?.pauseForPrivacy() } else { session?.unlock() }
    }

    func preferences(_ enabled: Bool? = nil) async {
        guard !settingBusy else { return }
        settingBusy = true
        defer { settingBusy = false }
        do {
            alertsAllowed = try await api.callAlerts(enabled)
            preferenceError = nil
            if alertsAllowed == false { clearIncoming() }
        } catch {
            if case ChatError.expired = error { expired = true }
            preferenceError = errorText(error)
        }
    }

    var mediaEvents = false
    var deviceAlerts = true {
        didSet { if !deviceAlerts && incoming != nil { clearIncoming() } }
    }

    func taken(_ id: String?) {
        if incoming?.callId == id { clearIncoming() }
    }

    func enter(_ room: Room, _ entry: ActiveCall, listenOnly: Bool = false) {
        guard !locked, session == nil, !rejecting, RoomInvite.valid(entry.id) else { return }
        if incoming?.callId == entry.id { clearIncoming() }
        guard incoming == nil else { return }
        begin(CallSignal(roomId: room.id, callId: entry.id, type: entry.takeover ? "TAKEOVER" : "JOIN",
                         video: entry.video), title: room.title, listenOnly: listenOnly)
    }

    func receive(_ signal: CallSignal) {
        guard deviceAlerts else { return }
        guard session == nil || session?.ended != nil else { return }
        if signal.invitation, signal.senderEmail != api.member.email, signal.callId != lastCall {
            guard !signal.matches(incoming) else { return }
            if session?.ended != nil { session = nil }
            revision += 1
            problem = nil
            receivedAt = .now
            incoming = signal
        } else if signal.terminalReason != nil && signal.matches(incoming) {
            if let incoming, ["HANGUP", "DISCONNECTED"].contains(signal.type) {
                record(CallRecord(incoming, incoming.caller, .missed))
            }
            clearIncoming()
        }
    }

    private func expiredInvitation() {
        if let incoming, receivedAt.duration(to: .now) >= .seconds(30) {
            record(CallRecord(incoming, incoming.caller, .missed))
        }
        clearIncoming()
    }

    private func clearIncoming() {
        revision += 1
        if let incoming { lastCall = incoming.callId }
        incoming = nil
        problem = nil
    }

    // Recover invitations missed while sleeping, and dismiss a call answered
    // on another device. A late HTTP reply cannot replace newer STOMP state.
    func checkIncoming() async -> Int {
        guard deviceAlerts, !rejecting, session == nil || session?.ended != nil else { return 8 }
        let current = revision
        do {
            let invitation = try await api.incomingCall()
            guard current == revision, !Task.isCancelled else { return 8 }
            if let invitation { receive(invitation) }
            else if incoming != nil { expiredInvitation() }
        } catch {
            if case ChatError.expired = error { expired = true }
            if current == revision, incoming != nil, receivedAt.duration(to: .now) > .seconds(45) { expiredInvitation() }
            return max(8, (error as? ChatError)?.delay ?? 0)
        }
        return 8
    }

    func monitor() async {
        while !Task.isCancelled && !expired {
            let seconds = await checkIncoming()
            do { try await Task.sleep(for: .seconds(seconds)) } catch { return }
        }
    }

    func decline() async {
        guard let call = incoming, !rejecting else { return }
        rejecting = true
        revision += 1
        defer { rejecting = false }
        do {
            try await api.rejectCall(call.callId)
            if call.matches(incoming) { record(CallRecord(call, call.caller, .declined)); clearIncoming() }
        } catch {
            if case ChatError.expired = error { expired = true }
            if call.matches(incoming) { problem = errorText(error) }
        }
    }

    func accept(title: String, listenOnly: Bool = false) {
        guard !locked, let invitation = incoming, !rejecting, session == nil else { return }
        var start = invitation.control("ACCEPT")
        start.video = invitation.video
        begin(start, title: title, listenOnly: listenOnly)
    }

    func dial(_ room: Room, video: Bool) {
        guard !locked, incoming == nil, session == nil, !rejecting else { return }
        let start = CallSignal(roomId: room.id, callId: UUID().uuidString.lowercased(), type: "CALL", video: video)
        begin(start, title: room.title)
    }

    func redial() {
        guard let previous = session, previous.ended != nil, !locked, incoming == nil else { return }
        let start = CallSignal(roomId: previous.start.roomId, callId: UUID().uuidString.lowercased(),
                               type: "CALL", video: previous.video)
        begin(start, title: previous.title, listenOnly: previous.listenOnly)
    }

    private func begin(_ start: CallSignal, title: String, listenOnly: Bool = false) {
        clearIncoming()
        let call = CallSession(start: start, title: title, api: api, window: window, media: makeMedia(),
                               listenOnly: listenOnly)
        call.mediaEvents = mediaEvents
        session = call
        call.onFinish = { [weak self] finished in
            guard let self, self.session === finished else { return }
            if finished.retryInvitation, self.lastCall == start.callId {
                self.lastCall = nil
                self.revision += 1
                Task { [weak self] in _ = await self?.checkIncoming() }
                return
            }
            let outcome: CallRecord.Outcome = finished.connectedAt == nil ? .failed : start.type == "CALL" ? .outgoing : .incoming
            self.record(CallRecord(start, title, outcome, duration: finished.connectedAt == nil ? nil : finished.elapsed))
        }
        call.run { [weak self, weak call] in
            if self?.session === call { self?.expired = true }
        }
    }

    func hangUp() {
        revision += 1
        session?.finish()
        session = nil
    }

    func left(_ room: String) {
        if session?.start.roomId == room { hangUp() }
        if incoming?.roomId == room { clearIncoming() }
        history.removeAll { $0.room == room }
        offline?.store?.saveCalls(history)
    }

    func shutdown() {
        hangUp()
        clearIncoming()
    }
}
