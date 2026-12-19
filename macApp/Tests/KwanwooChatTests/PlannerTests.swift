import Foundation
import Testing
@testable import KwanwooChat

func installStudyFixtures(_ server: Fixture) async {
    await server.stub("GET", "/api/organizer/rooms", """
        [{"roomId":"g-1","placement":"PINNED","bypassQuiet":false,"notice":"내일 만나요","noticeId":"p1"},
         {"roomId":"d-2","placement":"ARCHIVED","bypassQuiet":true}]
        """)
    await server.stub("GET", "/api/organizer",
        #"{"quiet":{"start":"22:00","end":"08:00"},"pending":[{"id":"send-1","roomId":"g-1","body":"자료를 챙겨 주세요.","at":"2027-01-15T08:30:00","failed":false}]}"#)
    await server.stub("GET", "/api/mobile/push/rooms/g-1/mute", #"{"enabled":false}"#)
    await server.stub("GET", "/api/mobile/push/rooms/d-2/mute", #"{"enabled":false}"#)
    await server.stub("GET", "/api/organizer/rooms/g-1", """
        {"messages":[{"id":"p1","text":"내일 만나요"}],"canConfirm":[3],
         "polls":[{"id":1,"title":"스터디 시간","options":["오전 10시","오후 2시"],"counts":[2,1],"myChoice":0,"endsAt":"2027-01-03T09:20:00","closed":false},
         {"id":3,"title":"이번 주 장소","options":["도서관","세미나실"],"counts":[2,0],"endsAt":"2026-12-13T13:20:00","closed":true}]}
        """)
    await server.stub("GET", "/api/studio/rooms/g-1", """
        {"announcement":"스터디는 토요일에 진행합니다.","host":true,"canDelegate":true,"hostId":42,
         "members":[{"id":1,"name":"유나"},{"id":2,"name":"민수"},{"id":42,"name":"테스터"}],
         "tasks":[{"id":5,"body":"자료 취합","assignee":"유나","due":"2027-01-02","editable":true,"removable":true,"assigneeId":1,"state":"DOING","meetingId":3,"revision":2}],
         "pins":[{"id":"p1","text":"내일 만나요"}]}
        """)
    await server.stub("GET", "/api/studio/rooms/g-1/meetings", """
        [{"id":3,"title":"이번 주 모임 · 도서관","at":"2027-01-02T09:00:00","manager":true,"revision":7,
          "notes":"첫 번째 안건은 발표 자료 검토입니다.","replies":[{"name":"유나","answer":"YES","mine":false}],"repeatable":true}]
        """)
    await server.stub("GET", "/api/studio/rooms/g-1/resources",
        #"[{"id":"p1","text":"자료 https://example.invalid/report.pdf 안내 https://example.invalid/guide"}]"#)
    await server.stub("GET", "/api/follow/following", #"{"following":[],"nextCursor":0}"#)
    await server.stub("GET", "/api/board/search",
        #"{"boards":[{"id":12,"content":"스터디 회의 결과","member":{"email":"peer@example.invalid","name":"유나"},"img":[],"registerTime":"2026-12-13T09:30:00"}],"nextCursor":0}"#)
}

extension URLRequest {
    func payload() throws -> [String: Any] {
        let data = try #require(httpBody)
        let object = try JSONSerialization.jsonObject(with: data)
        return try #require(object as? [String: Any])
    }
}

@MainActor @Test func pinArchiveAndMutedRoomException() async throws {
    let server = Fixture()
    await installStudyFixtures(server)
    let api = try await server.session()
    let planner = Planner(api: api)
    try await planner.refresh()
    let rooms = try await api.rooms()
    #expect(planner.list(rooms, archived: true).map(\.id) == ["d-2"])
    #expect(planner.list(rooms, archived: false).map(\.id) == ["g-1"])
    #expect(planner.row("g-1").noticeId == "p1")
    let date = try #require(KoreaTime.date("2027-01-01T23:00"))
    #expect(try await !planner.allowsAlert("g-1", at: date))
    #expect(try await planner.allowsAlert("d-2", at: date))
    await server.stub("PUT", "/api/mobile/push/rooms/d-2/mute", #"{"enabled":true}"#)
    _ = try await planner.mute("d-2", value: true)
    #expect(try await !planner.allowsAlert("d-2", at: date))
    await server.stub("POST", "/api/organizer/rooms/d-2/settings", "")
    try await planner.place("d-2", placement: .pinned, bypass: false)
    #expect(planner.list(rooms, archived: true).isEmpty)
    let post = try #require(await server.requests.last)
    #expect(try post.payload()["bypassQuiet"] as? Bool == false)
    #expect(try post.payload()["placement"] as? String == "PINNED")
    await server.stub("POST", "/api/organizer/rooms/d-2/settings", "{}", status: 403)
    await #expect(throws: ChatError.self) { try await planner.place("d-2", placement: .archived) }
    #expect(planner.row("d-2").placement == .pinned)
}

@Test func quietBoundariesAndScheduledMessagesUseKoreanTime() async throws {
    let night = QuietHours(start: "22:00", end: "08:00")
    #expect(night.contains("22:00") && night.contains("07:59"))
    #expect(!night.contains("08:00") && !night.contains("21:59"))
    #expect(QuietHours(start: "09:00", end: "12:00").contains("10:00"))
    #expect(!QuietHours().contains("12:00"))
    let server = Fixture()
    await installStudyFixtures(server)
    let api = try await server.session()
    #expect(try await api.agenda().pending.first?.body == "자료를 챙겨 주세요.")
    await server.stub("POST", "/api/organizer/quiet", "")
    try await api.quiet(QuietHours())
    let quiet = try #require(await server.requests.last)
    #expect(try quiet.payload()["start"] is NSNull)
    let at = Date().addingTimeInterval(3600)
    await server.stub("POST", "/api/organizer/rooms/g-1/schedule", "")
    try await api.schedule("g-1", text: " 안내 ", at: at)
    let request = try #require(await server.requests.last)
    #expect(try request.payload()["at"] as? String == KoreaTime.stamp(at))
    #expect(KoreaTime.stamp(Date(timeIntervalSince1970: 0)) == "1970-01-01T09:00")
    await #expect(throws: ChatError.self) { try await api.schedule("g-1", text: "거절", at: .distantPast) }
    await server.stub("POST", "/api/organizer/cancel/send-1", "")
    try await api.cancelSchedule("send-1")
}

@Test func noticesRolesPollVotingAndMeetingConfirmation() async throws {
    let server = Fixture()
    await installStudyFixtures(server)
    let api = try await server.session()
    await server.stub("PUT", "/api/studio/rooms/g-1/roles", "")
    try await api.delegate("g-1", role: "DEPUTY", member: nil)
    let delegated = try #require(await server.requests.last)
    #expect(try delegated.payload()["member"] is NSNull)
    await server.stub("PUT", "/api/studio/rooms/g-1/notice", "")
    await server.stub("POST", "/api/organizer/rooms/g-1/notice", "")
    try await api.announcement("g-1", body: "안내")
    try await api.notice("g-1", message: "p1")
    let plan = try await api.plan("g-1")
    #expect(plan.polls.last?.winner(0) == true)
    #expect(plan.polls.last?.winner(1) == false)
    #expect(!plan.polls[0].winner(0))
    await #expect(throws: ChatError.self) { try await api.makePoll("g-1", title: "투표", options: ["A"," A"], hours: 1) }
    await server.stub("POST", "/api/chat/rooms/g-1/polls", "", status: 204)
    try await api.makePoll("g-1", title: "투표", options: ["A","B"], hours: 24)
    let request = try #require(await server.requests.last)
    #expect(try request.payload()["options"] as? [String] == ["A","B"])
    await server.stub("PUT", "/api/chat/rooms/g-1/polls/1/vote", "", status: 204)
    try await api.vote("g-1", id: 1, index: 0)
    await server.stub("POST", "/api/organizer/rooms/g-1/meeting", "")
    try await api.confirm("g-1", poll: 3, option: 0, at: Date().addingTimeInterval(3600))
    let frame = Frame(command: "MESSAGE", subscription: "s", body: Data(#"{"action":"POLL_UPDATED"}"#.utf8))
    guard case .pollUpdated = try Event.decode(frame, room: "g-1", subscription: "s") else {
        Issue.record("Poll update lost")
        return
    }
}
