import Foundation
import Testing
@testable import KwanwooChat

private let own = Message(id: "m1", type: "TALK", member: nil, email: "me@example.invalid",
                          registerTime: "2026-12-16T09:02:11.123456", message: "처음 메시지")

private extension URLRequest {
    func json() throws -> [String: String] {
        try JSONDecoder().decode([String: String].self, from: #require(httpBody))
    }
    func parameter(_ key: String) -> String? {
        URLComponents(url: url!, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == key }?.value
    }
}

@MainActor
private func activeRoom(_ server: Fixture) async throws -> (Inbox, Conversation) {
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let channel = Channel(server.peer)
    inbox.channel = channel
    let chat = try #require(inbox.active)
    await chat.sync(channel)
    chat.receive(.posted(own))
    return (inbox, chat)
}

@Test func authorRoleClockAndContentRules() throws {
    let me = Member(email: own.email!, name: "작성자")
    let admin = Member(email: "admin@example.invalid", name: nil, role: "ADMIN")
    let peer = Member(email: "user@example.invalid", name: nil)
    let sent = try #require(own.registerTime.serverDate)
    #expect(own.permitsEdit(by: me, now: sent + 86_399))
    #expect(!own.permitsEdit(by: me, now: sent + 86_400))
    #expect(own.permitsRemoval(by: me, now: sent + 1_799))
    #expect(!own.permitsRemoval(by: me, now: sent + 1_800))
    #expect(!own.permitsEdit(by: peer, now: sent))
    #expect(!own.permitsRemoval(by: peer, now: sent))
    #expect(own.permitsEdit(by: admin, now: sent))
    #expect(!own.permitsEdit(by: admin, now: sent + 86_400))
    #expect(own.permitsRemoval(by: admin, now: sent + 86_400))
    var shared = own
    shared.sharedBoardId = 42
    #expect(!shared.permitsEdit(by: me, now: sent))
    var censored = own
    censored.censored = true
    #expect(!censored.permitsEdit(by: admin, now: sent))
    for type in ["IMAGE", "ENTER", "QUIT"] {
        let message = Message(id: "id", type: type, member: me, email: nil, registerTime: own.registerTime, message: "내용")
        #expect(!message.permitsEdit(by: me, now: sent))
        #expect(message.permitsRemoval(by: admin, now: sent) == (type == "IMAGE"))
    }
}

@MainActor @Test func serverClockAndFailedMutationLeaveMessageIntact() async throws {
    let server = Fixture()
    await server.stub("GET", "/api/chat/load", #"{"message":[],"serverTime":"2026-12-16T09:32:12"}"#)
    let (inbox, chat) = try await activeRoom(server)
    let now = try #require(chat.serverNow)
    #expect(own.permitsEdit(by: inbox.api.member, now: now))
    #expect(!own.permitsRemoval(by: inbox.api.member, now: now))
    await #expect(throws: ChatError.self) { try await chat.delete(own, scope: .everyone) }
    await #expect(throws: ChatError.self) { try await chat.edit(own, text: String(repeating: "가", count: 256)) }
    #expect(await server.requests.allSatisfy { $0.httpMethod != "DELETE" && $0.httpMethod != "PATCH" })
    await server.stub("PATCH", "/api/chat/message/m1", #"{"message":"수정 불가"}"#, status: 409)
    await #expect(throws: ChatError.self) { try await chat.edit(own, text: "거부될 수정") }
    await server.stub("DELETE", "/api/chat/message/m1", #"{"message":"권한 없음"}"#, status: 403)
    await #expect(throws: ChatError.self) { try await chat.delete(own, scope: .personal) }
    #expect(chat.message("m1")?.text == own.text)
}

@MainActor @Test func editAndDeleteForEveryoneUseServerEvents() async throws {
    let server = Fixture()
    let (inbox, chat) = try await activeRoom(server)
    chat.input.reply = own
    await server.stub("PATCH", "/api/chat/message/m1",
        #"{"result":"m1","event":{"id":"m1","action":"UPDATED","message":"수정본","roomId":"g-1"}}"#)
    try await chat.edit(own, text: "  수정본 ")
    let patch = try #require(await server.requests.last)
    #expect(try patch.json() == ["message":"수정본"])
    #expect(chat.message("m1")?.edited == true)
    #expect(chat.input.reply?.text == "수정본")
    #expect(inbox.rooms.first?.lastMessage == "수정본")
    await server.stub("DELETE", "/api/chat/message/m1",
        #"{"result":"m1","scope":"ALL","event":{"action":"DELETED_FOR_ALL","id":"m1","message":"삭제된 메시지입니다"}}"#)
    try await chat.delete(own, scope: .everyone)
    #expect(await server.requests.last?.parameter("scope") == "ALL")
    chat.receive(.posted(own))
    #expect(chat.input.reply == nil)
    #expect(chat.message("m1")?.deleted == true)
    #expect(chat.message("m1")?.actionable == false)
    #expect(chat.message("m1")?.message != own.message)
}

@MainActor @Test func personalHideSurvivesReplayRefreshAndRoomSwitch() async throws {
    let server = Fixture()
    let (inbox, chat) = try await activeRoom(server)
    let peer = try #require(chat.message("p1"))
    await server.stub("DELETE", "/api/chat/message/p1", #"{"result":"p1","scope":"ME"}"#)
    try await chat.delete(peer, scope: .personal)
    #expect(await server.requests.last?.parameter("scope") == "ME")
    chat.receive(.posted(peer))
    #expect(chat.message("p1") == nil)
    await #expect(throws: ChatError.self) { try await chat.locate("p1") }
    await server.stub("DELETE", "/api/chat/message/m1", #"{"result":"m1","scope":"ME"}"#)
    try await chat.delete(own, scope: .personal)
    await inbox.refresh()
    #expect(inbox.rooms.first?.lastMessage != own.text)
    inbox.select(inbox.rooms.last)
    inbox.select(inbox.rooms.first)
    let reopened = try #require(inbox.active)
    let channel = try #require(inbox.channel)
    await reopened.sync(channel)
    #expect(reopened.messages.isEmpty)
}

@MainActor @Test func hiddenRoomPreviewAfterLoginAndNewMessage() async throws {
    let server = Fixture()
    let suite = "KwanwooChatTests.\(UUID().uuidString)"
    let preferences = try #require(UserDefaults(suiteName: suite))
    defer { preferences.removePersistentDomain(forName: suite) }
    let api = try await server.session()
    let inbox = Inbox(api: api, preferences: preferences)
    let rooms = """
    {"list":[{"roomId":"g-1","name":"방","lastMessage":"처음 메시지","lastChatTime":"2026-12-16T09:02:11.123456"}]}
    """
    await server.stub("GET", "/api/chat/rooms", rooms)
    await inbox.refresh()
    inbox.hidePreview(own, in: "g-1")
    let reopened = Inbox(api: api, preferences: preferences)
    await reopened.refresh()
    #expect(reopened.rooms.first?.lastMessage == "내 대화에서 숨긴 메시지입니다.")
    let next = rooms.replacingOccurrences(of: "처음 메시지", with: "새 메시지")
                    .replacingOccurrences(of: "09:02:11", with: "09:02:12")
    await server.stub("GET", "/api/chat/rooms", next)
    await reopened.refresh()
    #expect(reopened.rooms.first?.lastMessage == "새 메시지")
}

@Test func editRaceAndDeletedAdminEvents() throws {
    var timeline = Timeline()
    timeline.merge([own])
    let start = timeline.revision
    var outdated = own
    outdated.edited = true
    let edit = Frame(command: "MESSAGE", subscription: "s",
                     body: Data(#"{"action":"UPDATED","id":"m1","roomId":"g-1","message":"최신","editedByAdmin":true}"#.utf8))
    guard case let .changed(update) = try Event.decode(edit, room: "g-1", subscription: "s") else {
        Issue.record("Expected an edit event")
        return
    }
    timeline.apply(update)
    timeline.merge([outdated], since: start)
    timeline.apply(Change(id: "m1", action: "UPDATED", message: "과거 응답"), since: start)
    #expect(timeline["m1"]?.text == "최신")
    #expect(timeline["m1"]?.editedByAdmin == true)
    timeline.apply(Change(id: "m1", action: "DELETED_FOR_ALL", message: nil, deletedByAdmin: true))
    timeline.apply(update)
    #expect(timeline["m1"]?.text.contains("관리자") == true)
}

@MainActor @Test func replyPreservesReferenceAndDraft() async throws {
    let server = Fixture()
    let (inbox, chat) = try await activeRoom(server)
    await server.stub("GET", "/api/chat/message/prior/reference",
        #"{"message":{"id":"prior","type":"TALK","message":"원문","registerTime":"2026-01-01T00:00:00"}}"#)
    try await chat.locate("prior")
    #expect(await server.requests.last?.parameter("roomId") == "g-1")
    #expect(chat.messages.first?.id == "prior")
    chat.input.text = "답장"
    chat.input.reply = chat.message("prior")
    chat.send()
    for _ in 0..<100 {
        if await server.peer.writes.last?.hasPrefix("SEND\n") == true { break }
        try await Task.sleep(for: .milliseconds(5))
    }
    let wire = try #require(await server.peer.writes.last)
    var parser = FrameBuffer()
    try parser.append(wire)
    let decoded = try parser.next()
    let fields = try JSONDecoder().decode([String:String].self, from: #require(decoded?.body))
    #expect(fields["replyToId"] == "prior")
    #expect(fields["message"] == "답장")
    chat.input.text = "다음 메시지"
    chat.receive(.posted(Message(id: try #require(fields["id"]), type: "TALK", member: inbox.api.member,
                                 email: nil, registerTime: own.registerTime, message: "답장", replyToId: "prior")))
    #expect(chat.input.reply == nil)
    #expect(chat.input.text == "다음 메시지")
}

@Test func reactionToggleAndBookmarkFolders() async throws {
    let server = Fixture()
    let api = try await server.session()
    let reaction = "/api/studio/reactions/chat/m1"
    await server.stub("GET", reaction, #"{"counts":{"❤️":1},"mine":null}"#)
    await server.stub("PUT", reaction, #"{"counts":{"❤️":2},"mine":"❤️"}"#)
    let current = try await api.reactions("m1")
    #expect(current.counts["❤️"] == 1)
    let added = try await api.reactions("m1", set: "❤️")
    #expect(added.mine == "❤️")
    #expect(await server.requests.last?.parameter("emoji") == "❤️")
    await server.stub("PUT", reaction, #"{"counts":{"❤️":1},"mine":null}"#)
    let removed = try await api.reactions("m1", set: "")
    #expect(removed.mine == nil)
    #expect(await server.requests.last?.parameter("emoji") == "")

    await server.stub("PUT", "/api/studio/saved/m1", "", status: 204)
    await server.stub("GET", "/api/studio/saved", #"[{"room":"g-1","id":"m1","text":"예제","folder":"과제"}]"#)
    await server.stub("DELETE", "/api/studio/saved/m1", "")
    try await api.bookmark("m1", folder: " 과제 ")
    let saved = try #require(await server.requests.last)
    #expect(try saved.json()["body"] == "과제")
    let list = try await api.saved("과제", page: 0)
    #expect(list.first?.room == "g-1")
    #expect(list.first?.folder == "과제")
    try await api.bookmark("m1", folder: nil)
    #expect(await server.requests.last?.httpMethod == "DELETE")
}

@Test func roomPinsSearchAndOriginalLinks() async throws {
    let server = Fixture()
    let api = try await server.session()
    await server.stub("GET", "/api/studio/rooms/g-1",
        #"{"members":[{"id":42,"name":"회원"}],"announcement":"공지","pins":[{"id":"m1","text":"알림"}],"hostId":42}"#)
    let info = try await api.info("g-1")
    #expect(info.pins.first?.id == "m1")
    #expect(info.members.first?.id == info.hostId)
    await server.stub("PUT", "/api/studio/pins/m1", "")
    for state in [true, false] {
        try await api.pin("m1", pinned: state)
        #expect(await server.requests.last?.parameter("pinned") == String(state))
    }
    await server.stub("GET", "/api/chat/messages/search",
        #"[{"id":"m1","text":"C++","sentAt":"2026-12-15T10:15:00"}]"#, headers: ["X-Has-Next":"true"])
    let (results, more) = try await api.search(room: "g-1", text: "C++", page: 1, from: "2026-12-15", to: "2026-12-16")
    #expect(results.first?.id == "m1")
    #expect(more)
    let search = try #require(await server.requests.last)
    #expect(search.parameter("page") == "1")
    #expect(search.parameter("roomId") == "g-1")
    #expect(search.parameter("to") == "2026-12-16")
    #expect(search.parameter("from") == "2026-12-15")
    #expect(search.url?.absoluteString.contains("C%2B%2B") == true)
    await #expect(throws: ChatError.self) { try await api.pin("../bad", pinned: true) }
}

@MainActor @Test func savedMessageOpensItsOwnRoomBeforeInitialHistory() async throws {
    let server = Fixture()
    let (inbox, old) = try await activeRoom(server)
    old.input.text = "이전 방 초안"
    await server.stub("GET", "/api/studio/saved",
        #"[{"room":"d-2","id":"prior","text":"원문","folder":"스터디"}]"#)
    await server.stub("GET", "/api/chat/message/prior/reference",
        #"{"message":{"id":"prior","type":"TALK","message":"원문","registerTime":"2026-01-01T00:00:00"}}"#)
    let saved = try await inbox.api.saved("", page: 0)
    let link = try #require(saved.first)
    try inbox.openMessage(room: #require(link.room), message: link.id)
    let chat = try #require(inbox.active)
    #expect(chat.room.id == "d-2")
    let target = try #require(chat.destination)
    try await chat.locate(target.id)
    #expect(await server.requests.last?.parameter("roomId") == "d-2")
    await server.simulateGap()
    await chat.sync(try #require(inbox.channel))
    #expect(chat.messages.count == 51)
    #expect(chat.messages.first?.text == "원문")
    #expect(await server.requests.allSatisfy { $0.url?.path != "/api/chat/missed" })
    #expect(throws: ChatError.self) { try inbox.openMessage(room: "left", message: "m1") }
    #expect(inbox.active === chat)
    inbox.select(old.room)
    #expect(inbox.active?.input.text == "이전 방 초안")
}

@Test func refreshRetainsEditMethodAndPayload() async throws {
    let server = Fixture()
    await server.configure(renew: true)
    let api = try await server.session()
    await server.stub("PATCH", "/api/chat/message/m1",
        #"{"result":"m1","event":{"id":"m1","action":"UPDATED","message":"변경"}}"#)
    let change = try await api.edit("m1", text: "변경")
    #expect(change.message == "변경")
    let edits = await server.requests.filter { $0.url?.path == "/api/chat/message/m1" }
    #expect(edits.count == 2)
    for edit in edits {
        #expect(edit.httpMethod == "PATCH")
        #expect(try edit.json() == ["message":"변경"])
    }
}

@Test func linkedTodoAndReportBodies() async throws {
    let server = Fixture()
    let api = try await server.session()
    await server.stub("POST", "/api/todo", #"{"result":3}"#)
    try await api.addTask("m1", room: "g-1", text: "회의 준비", due: "2026-12-22")
    let todo = try #require(await server.requests.last)
    #expect(try todo.json() == ["content":"회의 준비", "roomId":"g-1", "messageId":"m1", "dueDate":"2026-12-22"])
    try await api.addTask("m1", room: "g-1", text: "회의 준비", due: "2026-12-22", start: "2026-12-20")
    let period = try #require(await server.requests.last)
    #expect(try period.json() == ["content":"회의 준비", "roomId":"g-1", "messageId":"m1",
                                  "startDate":"2026-12-20", "dueDate":"2026-12-22"])
    await server.stub("POST", "/api/report", #"{"result":4}"#)
    let other = Message(id: "r1", type: "TALK", member: nil, email: "peer@example.invalid",
                        registerTime: own.registerTime, message: "신고 대상")
    try await api.report(other, reason: .other, detail: "기타 사유", description: "테스트 신고")
    let report = try #require(await server.requests.last)
    #expect(try report.json() == ["targetType":"CHAT_MESSAGE", "targetId":"r1", "reason":"ETC",
                                 "reasonDetail":"기타 사유", "description":"테스트 신고", "snapshot":"신고 대상"])
}
