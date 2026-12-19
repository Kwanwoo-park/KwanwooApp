import CryptoKit
import Foundation
import Testing
@testable import KwanwooChat

private func temporaryStore() throws -> OfflineStore {
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    return try OfflineStore(directory: dir, key: SymmetricKey(size: .bits256))
}

@MainActor @Test func offlineDraftRestoresTextReplyPictureAndRetry() async throws {
    let member = Member(email: "me@example.invalid", name: "테스터")
    let offline = Offline(member)
    #expect(offline.store == nil)
    let store = try temporaryStore()
    defer { try? store.erase() }
    offline.store = store
    let composer = Composer()
    composer.bind(offline, room: "g-1")
    composer.text = "사진 보내기 전 초안"
    composer.reply = Message(id: "p1", type: "TALK", member: member, email: nil, registerTime: "", message: "안내")
    let file = try Attachment(data: pixel)
    composer.attachments = [file]
    composer.pending = Outgoing(id: "retry", roomId: "g-1", message: composer.text, replyToId: "p1")
    store.flush()
    #expect(store.draft("d-2") == nil)
    let files = try FileManager.default.contentsOfDirectory(at: store.directory, includingPropertiesForKeys: nil)
    #expect(files.count == 2)
    for url in files {
        let bytes = try Data(contentsOf: url)
        #expect(bytes.range(of: Data(composer.text.utf8)) == nil)
        #expect(bytes.range(of: pixel) == nil)
        #expect(!url.lastPathComponent.contains("g-1"))
    }
    let restored = Composer()
    restored.bind(offline, room: "g-1")
    for _ in 0..<100 where restored.importing { try await Task.sleep(for: .milliseconds(10)) }
    #expect(restored.text == composer.text)
    #expect(restored.referenceToRestore == "p1")
    #expect(restored.pending?.id == "retry")
    #expect(restored.attachments.first?.id == file.id)
    #expect(restored.attachments.first?.data == pixel)
    restored.attachments = []
    restored.pending = nil
    restored.referenceToRestore = nil
    restored.text = ""
    store.flush()
    #expect(try FileManager.default.contentsOfDirectory(atPath: store.directory.path).isEmpty)
}

@MainActor @Test func attachmentFinishingAfterLeaveDoesNotRecreateDraft() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    let store = try temporaryStore()
    defer { try? store.erase() }
    inbox.offline.store = store
    await inbox.refresh()
    let room = try #require(inbox.rooms.first)
    inbox.select(room)
    let input = try #require(inbox.active?.input)
    input.text = "임시 저장"
    #expect(store.draft(room.id) != nil)
    await server.stub("DELETE", "/api/chat/rooms/g-1/membership", #"{"result":1}"#)
    try await inbox.leave(room)
    input.attachments = [try Attachment(data: pixel)]
    store.flush()
    #expect(try FileManager.default.contentsOfDirectory(atPath: store.directory.path).isEmpty)
}

@Test func historyLimitsUpdatesAndPruning() async throws {
    let store = try temporaryStore()
    defer { try? store.erase() }
    let room = Room(roomId: "g-1", name: "모임", groupName: nil, participants: nil)
    var messages = (1...55).map {
        Message(id: "p\($0)", type: "TALK", member: nil, email: nil, registerTime: "", message: "내용 \($0)")
    }
    messages[10].censored = true
    messages[11].status = "DELETED_FOR_ALL"
    store.record(LocalHistory(room: room, messages: messages))
    let first = try await store.histories()
    #expect(first.first?.lines.count == 48)
    #expect(first.first?.lines.first?.id == "p6")
    store.change(Change(id: "p55", action: "UPDATED", message: "수정"), room: room.id)
    store.change(Change(id: "p6", action: "DELETED_FOR_ALL", message: nil), room: room.id)
    let second = try await store.histories()
    #expect(second.first?.lines.first?.id == "p7")
    #expect(second.first?.lines.last?.text == "수정")
    store.prune(keeping: ["d-2"])
    #expect(try await store.histories().isEmpty)
}

@MainActor @Test func readMarkerUsesTimeAndIDAndStaysAtOriginalBoundary() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let channel = Channel(server.peer)
    inbox.channel = channel
    let chat = try #require(inbox.active)
    await server.stub("GET", "/api/chat/load", """
        {"lastReadId":"a","lastReadAt":"2026-12-15T15:23","message":[
         {"id":"b","type":"TALK","message":"새 글","registerTime":"2026-12-15T15:23:00"},
         {"id":"a","type":"TALK","message":"읽은 글","registerTime":"2026-12-15T15:23:00.000"}]}
        """)
    await chat.sync(channel)
    #expect(chat.firstUnreadID == "b")
    chat.receive(.changed(Change(id: "b", action: "DELETED_FOR_ALL", message: nil)))
    chat.receive(.posted(Message(id: "c", type: "TALK", member: nil, email: nil,
                                 registerTime: "2026-12-15T15:24:00", message: "방을 연 뒤 도착")))
    #expect(chat.firstUnreadID == nil)
    #expect("2026-12-15T15:24:00.010".chatSortStamp == "2026-12-15T15:24:00.01".chatSortStamp)
}

@MainActor @Test func reactionRefreshOnlyFetchesVisibleRows() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let channel = Channel(server.peer)
    inbox.channel = channel
    let chat = try #require(inbox.active)
    await chat.sync(channel)
    chat.receive(.posted(Message(id: "p2", type: "TALK", member: nil, email: nil,
                                 registerTime: "2026-12-15T15:24:00", message: "다른 글")))
    await server.stub("GET", "/api/studio/reactions/chat/p1", #"{"counts":{"👏":3},"mine":null}"#)
    chat.visibleMessages = ["p1"]
    let polling = Task { await chat.refreshVisible() }
    defer { polling.cancel() }
    for _ in 0..<100 where chat.reactions["p1"] == nil { try await Task.sleep(for: .milliseconds(20)) }
    #expect(chat.reactions["p1"]?.counts["👏"] == 3)
    #expect(chat.reactions["p2"] == nil)
    #expect(await server.requests.filter { $0.url?.path.contains("/reactions/") == true }.count == 1)
}

@MainActor @Test func previewUpdatesFromServerFailClosed() async throws {
    let server = Fixture()
    let planner = Planner(api: try await server.session())
    let path = "/api/mobile/push/preview"
    await server.stub("PUT", path, #"{"enabled":true}"#)
    try await planner.previewSetting(true)
    #expect(planner.preview)
    await server.stub("GET", path, #"{"enabled":false}"#)
    try await planner.previewSetting()
    #expect(!planner.preview)
    try await planner.previewSetting(true)
    await server.stub("GET", path, "{}", status: 503)
    await #expect(throws: ChatError.self) { try await planner.previewSetting() }
    #expect(!planner.preview)
}

@Test func extendedHistoryKeepsOlderPagesAndReplacesOverlap() async throws {
    let store = try temporaryStore()
    defer { try? store.erase() }
    let room = Room(roomId: "g-1", name: "모임", groupName: nil, participants: nil)
    var messages = (1...110).map {
        Message(id: "p\($0)", type: "TALK", member: nil, email: nil, registerTime: "", message: "내용 \($0)")
    }
    store.record(LocalHistory(room: room, messages: messages, limit: 200), limit: 200)
    messages[75].censored = true
    let latest = LocalHistory(room: room, messages: Array(messages.suffix(50)), limit: 200)
    store.record(latest, keepingBefore: "p61", limit: 200)
    let merged = try await store.histories()
    #expect(merged.first?.lines.count == 109)
    #expect(merged.first?.lines.contains(where: { $0.id == "p76" }) == false)
    store.trimHistory(to: 50)
    #expect(try await store.histories().first?.lines.count == 50)
}
