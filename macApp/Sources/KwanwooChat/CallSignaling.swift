import Foundation

struct CallServer: Decodable, Sendable {
    let urls: [String]
    let username: String?
    let credential: String?
}

struct CallSignal: Codable, Sendable, Equatable {
    let roomId, callId, type: String
    var video: Bool?
    var targetEmail, senderEmail, senderName: String?
    var sdp, candidate, sdpMid: String?
    var sdpMLineIndex: Int32?
    var error: String?
    struct Participant: Codable, Sendable, Equatable { let email: String; let name: String? }
    var joined: [Participant]?
    var resumeKey: String?

    var label: String { video == true ? "영상 통화" : "음성 통화" }
    var caller: String { senderName?.nonempty ?? senderEmail?.nonempty ?? "참여자" }
    var invitation: Bool {
        type == "CALL" && video != nil && RoomInvite.valid(roomId) && RoomInvite.valid(callId) && error == nil
    }
    func matches(_ other: Self?) -> Bool { roomId == other?.roomId && callId == other?.callId }

    func control(_ command: String, to peer: String? = nil, sdp: String? = nil) -> Self {
        Self(roomId: roomId, callId: callId, type: command, targetEmail: peer, sdp: sdp)
    }

    var terminalReason: String? {
        if let error = error?.nonempty { return targetEmail == nil ? error : nil }
        switch type {
        case "HANGUP": return "통화가 종료되었습니다."
        case "REJECT": return "상대방이 통화를 거절했습니다."
        case "DISCONNECTED": return "상대방의 연결이 끊어졌습니다."
        case "ADMIN_TERMINATED": return "관리자가 통화를 종료했습니다."
        default: return nil
        }
    }

    static let path = "/api/audio/signal"
    func frame() throws -> String { try Frame.sendJSON(self, to: Self.path) }

    static func decode(_ frame: Frame) -> Self? {
        guard frame.command == "MESSAGE", frame.subscription == "calls" else { return nil }
        return try? JSONDecoder().decode(Self.self, from: frame.body)
    }
}

extension ChatAPI {
    func validateCallRoom(_ room: String) async throws {
        struct Details: Decodable {
            struct Participant: Decodable { let email: String }
            let roomId: String
            let participants: [Participant]
        }
        let value: Details = try await call("/api/chat/rooms/\(key(room))/details")
        guard value.roomId == room, value.participants.count > 1 else {
            throw ChatError.rejected(400, "채팅방에 두 명 이상 있어야 통화할 수 있습니다.")
        }
    }

    func callServers() async throws -> [CallServer] {
        struct Response: Decodable { let iceServers: [CallServer] }
        let result: Response = try await call("/api/chat/audio/ice-servers")
        guard !result.iceServers.isEmpty, result.iceServers.allSatisfy({ server in
            !server.urls.isEmpty && server.urls.allSatisfy {
                guard let scheme = URL(string: $0)?.scheme?.lowercased() else { return false }
                return ["stun", "stuns", "turn", "turns"].contains(scheme)
            }
        }) else { throw ChatError.rejected(0, "통화 연결 서버 정보를 가져오지 못했습니다.") }
        return result.iceServers
    }

    func incomingCall(_ room: String? = nil) async throws -> CallSignal? {
        let response = try await request("/api/chat/audio/incoming", query: room.map { ["roomId": $0] } ?? [:])
        if response.status == 204 { return nil }
        let signal = try JSONDecoder().decode(CallSignal.self, from: response.data)
        guard signal.invitation else { throw ChatError.invalidResponse }
        return signal
    }

    func rejectCall(_ id: String) async throws {
        try await request("/api/chat/audio/\(key(id))/reject", method: "POST")
    }

    func callAlerts(_ enabled: Bool? = nil) async throws -> Bool {
        struct Preference: Decodable { let enabled: Bool }
        let path = "/api/chat/audio/preference"
        let reply: Reply
        if let enabled { reply = try await write(path, method: "PATCH", fields: ["enabled": .flag(enabled)]) }
        else { reply = try await request(path) }
        return try JSONDecoder().decode(Preference.self, from: reply.data).enabled
    }
}

// The server counts STOMP sends across all sockets belonging to one member.
// Keep the same rolling limits and small timing margins as the mobile client.
@MainActor
final class SendWindow {
    private var sent = [ContinuousClock.Instant]()
    private var blocked: ContinuousClock.Instant?

    func delay(at now: ContinuousClock.Instant) -> Duration {
        sent.removeAll { $0.duration(to: now) >= .milliseconds(60_050) }
        var next = max(now, blocked ?? now)
        if sent.count >= 5 { next = max(next, sent[sent.count - 5] + .milliseconds(1_010)) }
        if sent.count >= 120 { next = max(next, sent[0] + .milliseconds(60_050)) }
        if next == now { sent.append(now) }
        return now.duration(to: next)
    }

    func pause(_ seconds: Int) {
        let now = ContinuousClock.now
        blocked = max(blocked ?? now, now + .seconds(max(1, min(seconds, 3600))))
    }

    func reserve() async throws {
        while true {
            try Task.checkCancellation()
            let wait = delay(at: .now)
            if wait == .zero { return }
            try await Task.sleep(for: wait)
        }
    }
}
