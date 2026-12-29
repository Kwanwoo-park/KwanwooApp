import CryptoKit
import Foundation
import Testing
@testable import KwanwooChat

@Test func offlineQueueIsIsolatedAndSurvivesHistoryReset() throws {
    let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    let store = try OfflineStore(directory: folder, key: SymmetricKey(size: .bits256))
    defer { try? store.erase() }
    let text = "연결되면 보낼 메시지"
    let row = Outgoing(id: "same-id", roomId: "r", message: text)
    try store.saveOutbox([row], room: "r")
    store.clearHistories()
    #expect(store.outbox("r").first?.id == row.id)
    #expect(store.outbox("other").isEmpty)
    let blobs = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)
    #expect(try Data(contentsOf: #require(blobs.first)).range(of: Data(text.utf8)) == nil)
    store.prune(keeping: ["other"])
    #expect(store.outbox("r").isEmpty)
}

@MainActor @Test func queuedTextReusesIDOnlyForTheSameReply() async throws {
    let inbox = Inbox(api: try await Fixture().session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let chat = try #require(inbox.active)
    let room = chat.room.id
    let pending = Outgoing(id: "retry", roomId: room, message: "같은 내용")
    chat.input.pending = pending
    chat.input.text = "  같은 내용 "
    inbox.client.queue(chat, store: nil)
    #expect(inbox.client.outbox[room]?.first?.id == pending.id)

    chat.input.pending = Outgoing(id: "different", roomId: room, message: pending.message, replyToId: "p1")
    chat.input.text = pending.message
    inbox.client.queue(chat, store: nil)
    let rows = try #require(inbox.client.outbox[room])
    #expect(rows.count == 2)
    #expect(rows.last?.id != "different")
    #expect(rows.last?.replyToId == nil)
}

@MainActor @Test func deviceRegistrationAndBinaryUseAuthenticatedMacTransport() async throws {
    let transport = Fixture()
    let inbox = Inbox(api: try await transport.session())
    await transport.stub("PUT", "/api/chat/client/devices", """
        [{"id":"mine","platform":"MACOS","version":"0.21.0","os":"macOS","label":"Studio",
          "messages":true,"calls":false,"online":false,"current":true}]
        """)
    try await inbox.client.register(inbox)
    #expect(!inbox.calls.deviceAlerts)
    #expect(inbox.client.current?.label == "Studio")
    let path = "/api/chat/rooms/g-1/files/blob"
    await transport.stub("PUT", path, "{}")
    let bytes = Data([0,1,127,255])
    try await inbox.api.request(path, method: "PUT", binary: bytes)
    let requests = await transport.requests
    #expect(requests.allSatisfy { $0.value(forHTTPHeaderField: "X-Chat-Platform") == "MACOS" })
    #expect(requests.last?.value(forHTTPHeaderField: "Content-Type") == "application/octet-stream")
    #expect(requests.last?.httpBody == bytes)
}

@MainActor @Test func transferredPeerReoffersWithoutTerminatingTheGroup() async throws {
    let server = Fixture()
    try await installCallFixtures(server)
    let media = FakeCallMedia()
    let calls = CallCenter(api: try await server.session(), makeMedia: { media })
    let rooms = try await calls.api.rooms()
    calls.dial(rooms[0],video: false)
    defer { calls.hangUp() }
    let call = try #require(calls.session)
    try await waitFor { call.started }
    var accepted = call.start.control("ACCEPT")
    accepted.senderEmail = "remote@example.invalid"
    await call.receive(accepted)
    var status = call.start.control("MEDIA")
    status.senderEmail = accepted.senderEmail
    status.sdp = "001"
    await call.receive(status)
    #expect(call.peerMedia["remote@example.invalid"]?.contains("화면 공유") == true)
    var replace = call.start.control("REPLACED")
    replace.senderEmail = accepted.senderEmail
    await call.receive(replace)
    #expect(media.removed.contains("remote@example.invalid"))
    #expect(media.offers.count == 2)
    #expect(call.ended == nil)
    await call.receive(call.start.control("TRANSFERRED"))
    #expect(call.ended?.contains("이어받") == true)
}

@Test func releaseNoticesCompareNumericComponents() {
    let release = ChatRelease(latest: "0.22.0", minimum: "0.9.0", notes: "", url: "", maintenance: "점검 예정")
    #expect(release.notice == "점검 예정 · 새 버전 0.22.0")
}
