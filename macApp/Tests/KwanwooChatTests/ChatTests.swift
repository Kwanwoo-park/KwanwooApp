import Foundation
import Testing
@testable import KwanwooChat

// No network or accounts. The fake peer uses the server's REST and STOMP payloads.
actor Peer: Socket {
    private let pipe = AsyncStream<String>.makeStream()
    private(set) var writes = [String]()

    func read() async throws -> String {
        for await frame in pipe.stream { return frame }
        throw ChatError.disconnected
    }

    func write(_ text: String) {
        writes.append(text)
        if text.starts(with: "CONNECT\n") { pipe.continuation.yield("\nCONNECTED\nversion:1.2\n\n\0") }
    }

    func broadcast(_ subscription: String, _ json: String) {
        pipe.continuation.yield("MESSAGE\nsubscription:\(subscription)\n\n\(json)\0")
    }

    nonisolated func close() { pipe.continuation.finish() }
    nonisolated func ping() {}
}

private let loginJSON = """
{"result":42,"member":{"id":42,"email":"me@example.invalid","name":"테스터"},"accessToken":"old","refreshToken":"first"}
"""
let sampleRooms = """
{"result":1,"list":[
{"roomId":"g-1","name":"유나 · 민수","groupName":"스터디 모임","lastMessage":"내일 만나요","unreadCount":2},
{"roomId":"d-2","name":"유나","groupName":null,"lastMessage":null,"unreadCount":0}]}
"""
private let received = """
{"id":"p1","registerTime":"2026-12-15T15:23:01","roomId":"g-1","type":"TALK",
"message":"내일 만나요","member":{"name":"유나","email":"peer@example.invalid"}}
"""

actor Fixture: Transport {
    let peer = Peer()
    var requests = [URLRequest]()
    private var stubs = [String: (String, Int, [String: String])]()

    func stub(_ method: String, _ path: String, _ json: String, status: Int = 200, headers: [String: String] = [:]) {
        stubs[method + " " + path] = (json, status, headers)
    }
    var catchUp = false
    func simulateGap() { catchUp = true }

    var denyLogin = false
    var requireRefresh = false
    var badSession = false
    var rejectMessage = false

    func configure(deny: Bool = false, renew: Bool = false, expired: Bool = false, reject: Bool = false) {
        denyLogin = deny
        requireRefresh = renew
        badSession = expired
        rejectMessage = reject
    }

    nonisolated func open(_ request: URLRequest) -> any Socket {
        #expect(request.url?.scheme == "wss")
        #expect(request.url?.path == "/ws/chat/websocket")
        #expect(request.value(forHTTPHeaderField: "Sec-WebSocket-Protocol") == "v12.stomp")
        #expect(request.value(forHTTPHeaderField: "Authorization") != nil)
        return peer
    }

    func fetch(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        requests.append(request)
        let url = try #require(request.url)
        #expect(url.scheme == "https")
        func result(_ json: String, status: Int = 200) -> (Data, HTTPURLResponse) {
            (Data(json.utf8), HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: nil)!)
        }
        switch url.path {
        case "/api/mobile/auth/login", "/api/mobile/auth/oauth/exchange":
            return denyLogin ? result(#"{"result":-1,"message":"로그인 실패"}"#, status: 401) : result(loginJSON)
        case "/api/mobile/auth/refresh":
            try await Task.sleep(for: .milliseconds(20))
            if badSession { return result("{}", status: 401) }
            return result(#"{"result":1,"accessToken":"new","refreshToken":"second"}"#)
        case "/api/mobile/auth/logout": return result(#"{"result":1}"#)
        default: break
        }
        if requireRefresh && request.value(forHTTPHeaderField: "Authorization") == "Bearer old" {
            return result("{}", status: 401)
        }
        #expect(request.value(forHTTPHeaderField: "Authorization") == (requireRefresh ? "Bearer new" : "Bearer old"))
        if let (json, status, headers) = stubs[(request.httpMethod ?? "GET") + " " + url.path] {
            return (Data(json.utf8), HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: headers)!)
        }
        switch url.path {
        case "/api/chat/sync": return result(#"{"nextCursor":0,"hasMore":false,"reset":false,"events":[]}"#)
        case "/api/chat/client/devices": return result("[]")
        case "/api/chat/client/release": return result(#"{"latest":"","minimum":"","url":"","notes":"","maintenance":""}"#)
        case "/api/chat/rooms": return result(sampleRooms)
        case "/api/chat/audio/incoming": return result("", status: 204)
        case "/api/chat/audio/preference": return result(#"{"result":1,"enabled":true}"#)
        case "/api/organizer/rooms": return result("[]")
        case "/api/organizer": return result(#"{"quiet":{},"pending":[]}"#)
        case "/api/mobile/push/preview": return result(#"{"enabled":false}"#)
        case "/api/chat/create": return result(#"{"result":9,"room":{"roomId":"d-2"}}"#)
        case "/api/chat/missed":
            let cursor = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?
                .first(where: { $0.name == "after" })?.value
            if cursor == "p1" {
                return result(#"{"hasMore":true,"message":[{"id":"p2","type":"TALK","message":"둘","registerTime":"2026-12-15T15:23:02"}]}"#)
            }
            #expect(cursor == "p2")
            return result(#"{"hasMore":false,"message":[{"id":"p3","type":"TALK","message":"셋","registerTime":"2026-12-15T15:23:03"}]}"#)
        case "/api/chat/load":
            if catchUp {
                let items = (4...53).reversed().map { i in
                    String(format: #"{"id":"p%d","type":"TALK","message":"test","registerTime":"2026-12-15T15:23:%02d"}"#, i, i)
                }
                return result("{\"message\":[" + items.joined(separator: ",") + "]}")
            }
            return result(url.query?.contains("g-1") == true ? "{\"message\":[\(received)]}" : #"{"message":[]}"#)
        case "/api/chat/message/check":
            if rejectMessage { return result(#"{"result":-1,"message":"금칙어"}"#, status: 403) }
            return result(#"{"result":1}"#)
        case "/api/chat/presence/active", "/api/chat/presence/inactive": return result(#"{"result":1}"#)
        case "/api/chat/message/abc/receipt":
            return result(#"{"id":"abc","type":"TALK","message":"안녕하세요","email":"me@example.invalid","registerTime":"2026-12-15T15:23:01"}"#)
        default: Issue.record("Unexpected request to \(url.path)"); throw ChatError.invalidResponse
        }
    }

    func session() async throws -> ChatAPI {
        try await ChatAPI.login(email: "  me@example.invalid ", password: " test ", transport: self)
    }
}

@Test func failedLoginIsNotRetried() async throws {
    let server = Fixture()
    await server.configure(deny: true)
    do {
        _ = try await server.session()
        Issue.record("Login unexpectedly succeeded")
    } catch {
        #expect(errorText(error) == "로그인 실패")
    }
    let requests = await server.requests
    #expect(requests.count == 1)
    #expect(requests[0].url?.query == nil)
    #expect(requests[0].httpMethod == "POST")
    let body = try JSONDecoder().decode([String:String].self, from: #require(requests[0].httpBody))
    #expect(body == ["email":"me@example.invalid", "password":" test "])
}

@Test func concurrentRenewalAndLogout() async throws {
    let server = Fixture()
    await server.configure(renew: true)
    let api = try await server.session()
    async let rooms = api.rooms()
    async let history = api.page("g-1")
    let (directory, page) = try await (rooms, history)
    #expect(directory.first?.title == "스터디 모임")
    #expect(page.message.first?.sender == "peer@example.invalid")
    try await api.logout()
    let requests = await server.requests
    #expect(requests.filter { $0.url?.path == "/api/mobile/auth/refresh" }.count == 1)
    let body = try JSONDecoder().decode([String:String].self, from: #require(requests.last?.httpBody))
    #expect(body == ["refreshToken":"second"])
    await #expect(throws: ChatError.self) { try await api.rooms() }
}

@Test func expiredSessionStops() async throws {
    let server = Fixture()
    await server.configure(renew: true, expired: true)
    let api = try await server.session()
    do {
        _ = try await api.rooms()
        Issue.record("Expired session continued")
    } catch ChatError.expired {}
    #expect(await server.requests.count == 3)
}

@Test func framesHandleUnicodeFragmentsAndMultipleMessages() throws {
    var parser = FrameBuffer()
    let outgoing = Outgoing(id: "x", roomId: "g-1", message: "한글 👍\n두 번째 줄")
    let text = try Frame.send(outgoing)
    try parser.append("\n\nCONNECTED\r\nversion:1.2\r\n\r\n\0" + text.dropLast(3))
    #expect(try parser.next()?.command == "CONNECTED")
    #expect(try parser.next() == nil)
    try parser.append(String(text.suffix(3)))
    let parsed = try parser.next()
    let frame = try #require(parsed)
    let sent = try JSONDecoder().decode([String:String].self, from: frame.body)
    #expect(sent["message"] == outgoing.message)
    #expect(sent["type"] == "TALK")
    #expect(sent["email"] == nil)
    #expect(text.contains("content-length:\(frame.body.count)\n"))
}

@Test func deduplicationAndLateDeletion() throws {
    var history = Timeline()
    let old = try JSONDecoder().decode(Message.self, from: Data(received.utf8))
    history.apply(Change(id: "p1", action: "UPDATED", message: "수정한 메시지"))
    history.merge([old, old])
    #expect(history.ordered.count == 1)
    #expect(history.ordered.first?.text == "수정한 메시지")
    history.apply(Change(id: "p1", action: "DELETED_FOR_ALL", message: nil))
    history.merge([old])
    #expect(history.ordered.first?.deleted == true)
    #expect(history.ordered.first?.text != old.text)
}

@MainActor
func waitFor(_ ready: () async -> Bool) async throws {
    let deadline = ContinuousClock.now + .seconds(2)
    while !(await ready()) {
        guard ContinuousClock.now < deadline else { throw ChatError.disconnected }
        try await Task.sleep(for: .milliseconds(10))
    }
}

@MainActor @Test func conversationRoundTripAndSwitching() async throws {
    let server = Fixture()
    let api = try await server.session()
    let inbox = Inbox(api: api)
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let task = Task { await inbox.listen() }
    defer { task.cancel() }
    try await waitFor { inbox.channel != nil }
    let channel = try #require(inbox.channel)
    let chat = try #require(inbox.active)
    await chat.sync(channel)
    #expect(chat.connected)
    #expect(chat.messages.first?.text == "내일 만나요")
    let peer = server.peer
    await peer.broadcast(chat.subscription, received)
    chat.input.text = "안녕하세요 👋"
    chat.send()
    try await waitFor { await peer.writes.last?.hasPrefix("SEND\n") == true }
    let sent = try #require(chat.input.pending)
    #expect(sent.id == UUID(uuidString: sent.id)?.uuidString.lowercased())
    let original = """
    {"id":"\(sent.id)","roomId":"g-1","message":"안녕하세요 👋","type":"TALK",
     "registerTime":"2026-12-15T15:25:00","email":"me@example.invalid"}
    """
    await peer.broadcast(chat.subscription, original)
    try await waitFor { !chat.input.sending }
    #expect(chat.input.text.isEmpty)
    #expect(chat.messages.map(\.text) == ["내일 만나요", "안녕하세요 👋"])
    await chat.read(sent.id)
    #expect(inbox.rooms.first?.unreadCount == 0)
    try await inbox.direct("peer@example.invalid")
    let direct = try #require(inbox.active)
    await direct.sync(channel)
    await peer.broadcast(chat.subscription, original)
    await peer.broadcast(direct.subscription, original)
    await peer.broadcast(direct.subscription, received.replacingOccurrences(of: "g-1", with: "d-2"))
    try await waitFor { !direct.messages.isEmpty }
    #expect(direct.messages.map(\.id) == ["p1"])
    #expect(await peer.writes.filter { $0.hasPrefix("CONNECT\n") }.count == 1)
    #expect(await peer.writes.contains(where: { $0.contains("destination:/sub/chat/room/d-2") }))
}

@MainActor @Test func validationAndReceipt() async throws {
    let server = Fixture()
    let api = try await server.session()
    let saved = try await api.receipt(Outgoing(id: "abc", roomId: "g-1", message: "안녕하세요"))
    #expect(saved.text == "안녕하세요")
    let input = Composer()
    input.text = String(repeating: "가", count: 254) + "👍"
    #expect(!input.canSend)
    input.text = "   "
    #expect(!input.canSend)
    input.text = String(repeating: "가", count: 255)
    #expect(input.canSend)
    await server.configure(reject: true)
    await #expect(throws: ChatError.self) { try await api.check("test") }
    let channel = Channel(server.peer)
    await #expect(throws: ChatError.self) { try await channel.subscribe(to: "invalid\nheader", id: "t") }
    #expect(await server.peer.writes.isEmpty)
}

@MainActor @Test func reconnectRecoversEveryMissingPage() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let chat = try #require(inbox.active)
    let channel = Channel(server.peer)
    inbox.channel = channel
    await chat.sync(channel)
    #expect(chat.messages.map(\.id) == ["p1"])
    await server.simulateGap()
    let replacement = Channel(Peer())
    inbox.channel = replacement
    await chat.sync(replacement)
    #expect(chat.connected)
    #expect(chat.messages.map(\.id) == (1...53).map { "p\($0)" })
}

@MainActor @Test func retryPreservesMessageIDAndDoesNotRecheckText() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let chat = try #require(inbox.active)
    let channel = Channel(server.peer)
    inbox.channel = channel
    await chat.sync(channel)
    chat.input.text = "다시 전송"
    chat.send()
    try await waitFor { await server.peer.writes.last?.hasPrefix("SEND\n") == true }
    let first = try #require(chat.input.pending)
    chat.receive(.limited("잠시 후 다시 시도해 주세요.", 0))
    #expect(chat.input.text == first.message)
    chat.send()
    try await waitFor { await server.peer.writes.filter { $0.hasPrefix("SEND\n") }.count == 2 }
    let attempts = await server.peer.writes.filter { $0.hasPrefix("SEND\n") }
    #expect(attempts.allSatisfy { $0.contains(first.id) })
    #expect(await server.requests.filter { $0.url?.path == "/api/chat/message/check" }.count == 1)
    chat.stop()
}
