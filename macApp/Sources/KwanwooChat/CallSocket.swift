import Foundation

// A call owns its socket because the server binds ACCEPT, SDP and HANGUP to
// the exact STOMP session. Reconnecting chat must not move an active call.
@MainActor
final class CallSocket {
    private let api: ChatAPI
    private let window: SendWindow
    private let start: CallSignal
    private var socket: (any Socket)?
    private var sentStart = false
    private var closed = false
    private var writer: Task<Void, Never>?
    private let outbox = AsyncStream<CallSignal>.makeStream()

    init(api: ChatAPI, start: CallSignal, window: SendWindow) {
        self.api = api
        self.start = start
        self.window = window
    }

    func connect(started: () -> Void, receive: (CallSignal) async -> Void) async throws {
        let transport = try await api.socket()
        guard !closed, !Task.isCancelled else { transport.close(); throw CancellationError() }
        socket = transport
        let channel = Channel(transport)
        try await channel.connect()
        try await channel.subscribeToCalls()
        try await window.reserve()
        if start.type == "ACCEPT" {
            let current = try await api.incomingCall(start.roomId)
            guard start.matches(current), current?.video == start.video else {
                throw ChatError.rejected(409, "이미 종료되었거나 다른 기기에서 받은 통화입니다.")
            }
        }
        try Task.checkCancellation()
        guard !closed else { throw CancellationError() }
        sentStart = true
        try await transport.write(start.frame())
        guard !closed else { return }
        started()
        writer = Task { [window, stream = outbox.stream] in
            do {
                for await signal in stream {
                    try await window.reserve()
                    try await transport.write(signal.frame())
                }
            } catch {
                if !Task.isCancelled { transport.close() }
            }
        }
        while !closed {
            let frame = try await channel.next()
            if frame.subscription == "limits" {
                struct Limit: Decodable { let destination, message, retryAfter: String? }
                let notice = try JSONDecoder().decode(Limit.self, from: frame.body)
                guard notice.destination == nil || notice.destination == CallSignal.path else { continue }
                let delay = Int(notice.retryAfter ?? "") ?? 1
                window.pause(delay)
                throw ChatError.rejected(429, notice.message ?? "신호 전송 한도를 초과했습니다.", retryAfter: delay)
            }
            guard let signal = CallSignal.decode(frame), start.matches(signal) else { continue }
            await receive(signal)
        }
    }

    func send(_ value: CallSignal) {
        guard !closed else { return }
        outbox.continuation.yield(value)
    }

    func ping() { socket?.ping() }

    func close(notify: Bool) {
        guard !closed else { return }
        closed = true
        outbox.continuation.finish()
        writer?.cancel()
        writer = nil
        guard let socket else { return }
        self.socket = nil
        guard notify, sentStart else { socket.close(); return }
        // Allow one bounded final write. The server also leaves on disconnect.
        let final = Task { [window, start] in
            defer { socket.close() }
            try await window.reserve()
            try await socket.write(start.control("HANGUP").frame())
        }
        Task {
            try? await Task.sleep(for: .milliseconds(1_250))
            final.cancel()
            socket.close()
        }
    }
}
