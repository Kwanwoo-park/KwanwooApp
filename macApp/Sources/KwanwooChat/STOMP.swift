import Foundation

protocol Socket: Sendable {
    func read() async throws -> String
    func write(_ text: String) async throws
    func ping()
    func close()
}

extension URLSessionWebSocketTask: Socket {
    func read() async throws -> String {
        switch try await receive() {
        case .string(let text): return text
        case .data(let data):
            guard let text = String(data: data, encoding: .utf8) else { throw ChatError.invalidResponse }
            return text
        @unknown default: throw ChatError.invalidResponse
        }
    }

    func write(_ text: String) async throws { try await send(.string(text)) }
    func ping() {
        sendPing { [weak self] error in
            if error != nil { self?.close() }
        }
    }
    func close() { cancel(with: .goingAway, reason: nil) }
}

struct Frame {
    let command: String
    let subscription: String?
    let body: Data

    static func send(_ outgoing: Outgoing) throws -> String {
        try sendJSON(outgoing, to: "/api/chat/message/send")
    }

    static func sendJSON(_ value: some Encodable, to destination: String) throws -> String {
        let data = try JSONEncoder().encode(value)
        return "SEND\ndestination:\(destination)\ncontent-type:application/json\ncontent-length:\(data.count)\n\n"
            + String(decoding: data, as: UTF8.self) + "\0"
    }
}

// Spring may split one frame across messages or deliver several frames in a single packet.
// This endpoint carries JSON, so any NUL in the payload is escaped by the JSON encoder.
struct FrameBuffer {
    private var buffer = ""

    mutating func append(_ chunk: String) throws {
        guard buffer.utf8.count + chunk.utf8.count <= 1_048_576 else { throw ChatError.invalidResponse }
        buffer += chunk
    }

    mutating func next() throws -> Frame? {
        while let end = buffer.firstIndex(of: "\0") {
            let raw = buffer[..<end].drop(while: \.isNewline).replacingOccurrences(of: "\r\n", with: "\n")
            buffer.removeSubrange(...end)
            if raw.isEmpty { continue }
            guard let split = raw.range(of: "\n\n") else { throw ChatError.invalidResponse }
            let headers = raw[..<split.lowerBound].split(separator: "\n")
            guard let command = headers.first else { throw ChatError.invalidResponse }
            let subscription = headers.first(where: { $0.hasPrefix("subscription:") })?.dropFirst(13)
            let data = Data(raw[split.upperBound...].utf8)
            if let length = headers.first(where: { $0.hasPrefix("content-length:") }),
               Int(length.dropFirst(15)) != data.count { throw ChatError.invalidResponse }
            return Frame(command: String(command), subscription: subscription.map(String.init), body: data)
        }
        return nil
    }
}

enum Event {
    case pollUpdated
    case posted(Message)
    case changed(Change)
    case limited(String, Int)

    private struct Envelope: Decodable {
        let action: String?
        let roomId: String?
        let message: String?
        let retryAfter: String?
    }

    static func decode(_ frame: Frame, room: String, subscription: String) throws -> Event? {
        guard frame.command == "MESSAGE" else { return nil }
        let decoder = JSONDecoder()
        let event = try decoder.decode(Envelope.self, from: frame.body)
        if frame.subscription == "limits" {
            return .limited(event.message ?? "잠시 후 다시 시도해 주세요.", Int(event.retryAfter ?? "") ?? 1)
        }
        guard frame.subscription == subscription, event.roomId == nil || event.roomId == room else { return nil }
        switch event.action {
        case "POLL_UPDATED": return .pollUpdated
        case "UPDATED", "DELETED_FOR_ALL": return .changed(try decoder.decode(Change.self, from: frame.body))
        case nil: return .posted(try decoder.decode(Message.self, from: frame.body))
        default: return nil
        }
    }
}

@MainActor
final class Channel {
    let socket: any Socket
    private var buffer = FrameBuffer()
    private(set) var subscriptions: [String: String] = [:]
    private var directoryVersion = 0

    init(_ socket: any Socket) { self.socket = socket }

    func next() async throws -> Frame {
        while true {
            try Task.checkCancellation()
            if let frame = try buffer.next() {
                guard frame.command != "ERROR" else { throw ChatError.disconnected }
                return frame
            }
            try await buffer.append(socket.read())
        }
    }

    func connect() async throws {
        let timeout = Task { [socket] in
            try await Task.sleep(for: .seconds(12))
            socket.close()
        }
        defer { timeout.cancel() }
        try await socket.write("CONNECT\naccept-version:1.2\nhost:\(ChatAPI.host)\n\n\0")
        guard try await next().command == "CONNECTED" else { throw ChatError.disconnected }
        try await socket.write("SUBSCRIBE\nid:limits\ndestination:/user/queue/request-limit\nack:auto\n\n\0")
    }

    func subscribeToCalls() async throws {
        try await socket.write("SUBSCRIBE\nid:calls\ndestination:/user/queue/audio-call\nack:auto\n\n\0")
    }

    func subscribe(to room: String, id: String) async throws {
        guard room.range(of: #"\A[a-zA-Z0-9_-]{1,128}\z"#, options: .regularExpression) != nil else {
            throw ChatError.invalidResponse
        }
        guard subscriptions[id] == nil else { return }
        subscriptions[id] = room
        do {
            try await socket.write("SUBSCRIBE\nid:\(id)\ndestination:/sub/chat/room/\(room)\nack:auto\n\n\0")
        } catch {
            subscriptions[id] = nil
            throw error
        }
    }

    func follow(_ rooms: [Room]) async throws {
        directoryVersion += 1
        let version = directoryVersion
        let joined = Set(rooms.map(\.id))
        for (id, room) in subscriptions where !joined.contains(room) {
            guard directoryVersion == version else { return }
            subscriptions[id] = nil
            try await socket.write("UNSUBSCRIBE\nid:\(id)\n\n\0")
        }
        for room in rooms {
            guard directoryVersion == version else { return }
            try Task.checkCancellation()
            try await subscribe(to: room.id, id: "room-" + room.id)
        }
    }
}
