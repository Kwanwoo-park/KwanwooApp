import Foundation
import Testing
@testable import KwanwooChat

@Test func assignmentWritesKeepMeetingKeyAndRevision() async throws {
    let server = Fixture()
    await installStudyFixtures(server)
    let api = try await server.session()
    let info = try await api.info("g-1")
    let task = try #require(info.tasks?.first)
    let token = UUID()
    await server.stub("POST", "/api/studio/rooms/g-1/tasks", "", status: 204)
    try await api.saveTask("g-1", task: nil, text: "  발표 준비 ", assignee: 1, due: nil,
                           state: "OPEN", meeting: 3, requestID: token)
    let create = try #require(await server.requests.last)
    let body = try create.payload()
    #expect(body["body"] as? String == "발표 준비")
    #expect(body["meetingId"] as? Int == 3)
    #expect(body["key"] as? String == token.uuidString.lowercased())
    #expect(body["due"] is NSNull)
    await server.stub("PATCH", "/api/studio/tasks/5", "", status: 204)
    try await api.saveTask("g-1", task: task, text: task.body, assignee: 2, due: task.due,
                           state: "DONE", meeting: 3, requestID: token)
    let patch = try #require(await server.requests.last)
    let update = try patch.payload()
    #expect(update["revision"] as? Int == 2)
    #expect(update["state"] as? String == "DONE")
    #expect(update["assignee"] as? Int == 2)
    #expect(update["meetingId"] == nil)
    await server.stub("DELETE", "/api/studio/tasks/5", "", status: 204)
    try await api.deleteTask(5)
}

@MainActor @Test func meetingAttendanceRepeatsAndVersionConflict() async throws {
    let server = Fixture()
    await installStudyFixtures(server)
    let api = try await server.session()
    let inbox = Inbox(api: api)
    let meetings = try await api.meetings("g-1", page: 0)
    let meeting = try #require(meetings.first)
    #expect(meeting.manager && meeting.repeatable && meeting.replies.first?.answer == "YES")
    let path = "/api/studio/rooms/g-1/meetings/3"
    await server.stub("PUT", path + "/attendance", "", status: 204)
    try await api.attend("g-1", meeting: 3, answer: "YES")
    #expect(await server.requests.last?.url?.query == "answer=YES")
    await server.stub("POST", path + "/repeat", "", status: 204)
    try await api.repeatMeeting("g-1", meeting: 3, weeks: 2)
    #expect(await server.requests.last?.url?.query == "weeks=2")
    await server.stub("PUT", path, #"{"message":"다른 회원이 수정했습니다."}"#, status: 409)
    let work = WorkState()
    var editing = true
    let date = try #require(KoreaTime.date("2027-03-21T10:00"))
    await work.perform(inbox) {
        try await api.editMeeting("g-1", meeting: meeting, notes: "다음 회의 안건", at: date)
        editing = false
    }
    #expect(work.problem != nil && editing && !work.busy)
    let request = try #require(await server.requests.last)
    let body = try request.payload()
    #expect(body["revision"] as? Int == 7)
    #expect(body["at"] as? String == "2027-03-21T10:00")
    #expect(body["notes"] as? String == "다음 회의 안건")
}

@Test func searchResourcesAndBoardSharing() async throws {
    let server = Fixture()
    await installStudyFixtures(server)
    let api = try await server.session()
    await server.stub("GET", "/api/studio/discover", """
        [{"title":"참여 중인 대화","items":[{"type":"CHAT","id":"g-1","label":"스터디","messageId":"p1"},
        {"type":"MEMBER","id":"1","label":"유나"}]}]
        """)
    let hits = try await api.findMessages(" 스터디 ")
    #expect(hits.map(\.id) == ["p1"] && hits.first?.room == "g-1")
    #expect(await server.requests.last?.url?.query?.contains("scope=CHAT") == true)
    let messages = try await api.resources("g-1", page: 0)
    #expect(messages.flatMap(WebResource.parse).map(\.file) == [true, false])
    let bad = MessageLink(id: "x", text: "file:///tmp/test https://user@example.invalid/link", room: "g-1", folder: nil, sentAt: nil)
    #expect(WebResource.parse(bad).isEmpty)
    let page = try await api.posts(nil, query: "", cursor: 0, before: nil)
    let post = try #require(page.boards.first)
    let key = UUID()
    await server.stub("POST", "/api/chat/message/share-board", #"{"id":"\#(key.uuidString)","result":1}"#)
    try await api.share(post.id, room: "g-1", key: key)
    let share = try #require(await server.requests.last)
    #expect(try share.payload()["boardId"] as? Int == 12)
    await #expect(throws: ChatError.self) { try await api.share(post.id, room: "g-1", key: UUID()) }
    await server.stub("GET", "/api/board/shared-previews", #"[{"boardId":12,"author":"유나","content":"회의 결과"}]"#)
    #expect(try await api.previews([12]).first?.author == "유나")
}

@Test func profileFollowingAndMemberReport() async throws {
    let server = Fixture()
    await installStudyFixtures(server)
    let api = try await server.session()
    let peer = Member(email: "peer@example.invalid", name: "유나")
    #expect(try await !api.follows(peer))
    await server.stub("POST", "/api/follow", #"{"result":1,"following":true}"#)
    #expect(try await api.follow(peer, enabled: true))
    await server.stub("GET", "/api/follow/following", """
        {"following":[{"follower":{"email":"me@example.invalid"},"following":{"email":"peer@example.invalid"}}],"nextCursor":2}
        """)
    #expect(try await api.follows(peer))
    #expect(try await api.contacts(api.member.email, following: true, page: 0).next == 1)
    await server.stub("DELETE", "/api/follow", #"{"result":1,"following":false}"#)
    #expect(try await !api.follow(peer, enabled: false))
    await server.stub("POST", "/api/report", #"{"result":1}"#)
    try await api.reportMember(peer, reason: .other, detail: "기타 사유", body: "상세 내용")
    let sent = try #require(await server.requests.last)
    let report = try sent.payload()
    #expect(report["targetType"] as? String == "MEMBER")
    #expect(report["targetId"] as? String == peer.email)
    #expect(report["reasonDetail"] as? String == "기타 사유")
}
