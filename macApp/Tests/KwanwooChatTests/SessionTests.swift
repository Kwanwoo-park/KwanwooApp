import Foundation
import os
import Testing
@testable import KwanwooChat

private struct TestStore: SessionStore {
    private let value = OSAllocatedUnfairLock<String?>(initialState: nil)
    func read() -> String? { value.withLock { $0 } }
    func write(_ token: String) { value.withLock { $0 = token } }
    func clear() { value.withLock { $0 = nil } }
}

@Test func remembersOnlyRefreshTokenAndClearsOnLogout() async throws {
    let store = TestStore()
    let server = Fixture()
    #expect(try await ChatAPI.restore(from: store, transport: server) == nil)
    #expect(await server.requests.isEmpty)
    let api = try await ChatAPI.login(email: "me@example.invalid", password: "test", transport: server, rememberIn: store)
    #expect(api.remembersLogin)
    #expect(store.read() == "first")
    await server.configure(renew: true)
    _ = try await api.rooms()
    #expect(store.read() == "second")
    try await api.logout()
    #expect(store.read() == nil)
}

@Test func restoresFromKeychainWithoutPasswordAndForgetsExpiredTokens() async throws {
    let server = Fixture()
    let store = TestStore()
    store.write("first")
    await server.configure(renew: true)
    await server.stub("GET", "/api/mobile/auth/me", #"{"email":"me@example.invalid","name":"테스터","role":"ADMIN"}"#)
    let restored = try await ChatAPI.restore(from: store, transport: server)
    #expect(restored?.member.admin == true)
    #expect(await server.requests.map { $0.url?.path } == ["/api/mobile/auth/refresh", "/api/mobile/auth/me"])
    #expect(store.read() == "second")
    await server.configure(renew: true, expired: true)
    await #expect(throws: ChatError.self) { try await ChatAPI.restore(from: store, transport: server) }
    #expect(store.read() == nil)
}

@MainActor @Test func backgroundRoomNotificationsAndRouting() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    let channel = Channel(server.peer)
    inbox.channel = channel
    try await channel.follow(inbox.rooms)
    try await channel.follow(inbox.rooms)
    #expect(await server.peer.writes.count == 2)
    inbox.select(inbox.rooms.first)
    inbox.foregroundRoom = "g-1"
    var alerts = [String]()
    inbox.notify = { alerts.append($0.id + $1.id) }
    func broadcast(_ id: String, _ room: String, _ email: String = "peer@example.invalid") throws {
        let body = """
        {"id":"\(id)","roomId":"\(room)","type":"TALK","message":"소식","email":"\(email)","registerTime":"2026-12-18T10:00:00"}
        """
        try inbox.route(Frame(command: "MESSAGE", subscription: "room-" + room, body: Data(body.utf8)), from: channel)
    }
    try broadcast("a", "d-2")
    try broadcast("a", "d-2")
    #expect(inbox.rooms.first?.id == "d-2")
    #expect(inbox.rooms.first?.lastMessage == "소식")
    #expect(inbox.rooms.first?.unreadCount == 1)
    #expect(inbox.active?.messages.isEmpty == true)
    try broadcast("b", "g-1")
    try broadcast("c", "d-2", "me@example.invalid")
    #expect(alerts == ["d-2a"])
    inbox.foregroundRoom = nil
    try broadcast("d", "g-1")
    #expect(alerts == ["d-2a", "g-1d"])
    try await channel.follow(inbox.rooms.filter { $0.id != "d-2" })
    try broadcast("e", "d-2")
    #expect(alerts.count == 2)
    #expect(await server.peer.writes.last?.hasPrefix("UNSUBSCRIBE") == true)
}

@MainActor @Test func delayedConfirmationsStayInTheirOriginalRoom() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    let channel = Channel(server.peer)
    try await channel.follow(inbox.rooms)
    let group = try #require(inbox.rooms.first)
    inbox.select(group)
    let draft = try #require(inbox.active?.input)
    draft.pendingPhoto = Outgoing(id: "photo", roomId: group.id, message: "사진을 보냈습니다", type: "IMAGE")
    draft.text = "보관할 초안"
    draft.reply = Message(id: "prior", type: "TALK", member: nil, email: "peer@example.invalid",
                          registerTime: "2026-12-18T09:00:00", message: "원문")
    inbox.select(inbox.rooms.last)
    let other = try #require(inbox.active)
    other.input.text = "다른 방"
    let posted = #"{"roomId":"g-1","id":"photo","type":"IMAGE","email":"me@example.invalid","message":"사진","registerTime":"2026-12-18T10:00:00"}"#
    let removed = #"{"roomId":"g-1","id":"prior","action":"DELETED_FOR_ALL"}"#
    for json in [posted, removed] {
        try inbox.route(Frame(command: "MESSAGE", subscription: "room-g-1", body: Data(json.utf8)), from: channel)
    }
    #expect(other.input.text == "다른 방")
    #expect(other.messages.isEmpty)
    #expect(draft.pendingPhoto == nil)
    #expect(draft.reply == nil)
    #expect(draft.text == "보관할 초안")
}

@Test func interruptedRestoreKeepsTheNewRefreshToken() async throws {
    let server = Fixture()
    let store = TestStore()
    store.write("first")
    await server.configure(renew: true)
    await server.stub("GET", "/api/mobile/auth/me", "{}", status: 503)
    await #expect(throws: ChatError.self) { try await ChatAPI.restore(from: store, transport: server) }
    #expect(store.read() == "second")
}
