import Foundation
import Testing
@testable import KwanwooChat

@Test func groupInvitesOnlyAcceptKnownURLsOrRoomIDs() throws {
    let invite = try #require(RoomInvite("  g-1 \n"))
    #expect(invite.link.absoluteString == "https://www.kwanwoo.site/chat/chatRoom?roomId=g-1")
    #expect(RoomInvite(invite.link.absoluteString)?.id == "g-1")
    for invalid in ["", "bad/room", "a\nb", "../other", "https://www.kwanwoo.site.invalid/chat/chatRoom?roomId=g-1",
                    "https://www.kwanwoo.site/chat/chatRoom?roomId=a&roomId=b",
                    "https://other@www.kwanwoo.site/chat/chatRoom?roomId=g-1",
                    "https://www.kwanwoo.site/chat/chatRoom?roomId=a%2Fb",
                    "https://www.kwanwoo.site/other?roomId=g-1"] {
        #expect(RoomInvite(invalid) == nil)
    }
}

@MainActor @Test func groupCreationMembershipAndLeaving() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await server.stub("POST", "/api/chat/createRoom", #"{"result":7,"roomId":"g-1"}"#)
    await #expect(throws: ChatError.self) { try await inbox.createGroup(" ") }
    await #expect(throws: ChatError.self) { try await inbox.createGroup(String(repeating: "가", count: 81)) }
    try await inbox.createGroup(" C++ 모임 ")
    let request = await server.requests.first { $0.url?.path == "/api/chat/createRoom" }
    #expect(request?.url?.absoluteString.contains("name=C%2B%2B%20") == true)
    #expect(inbox.active?.room.id == "g-1")
    let channel = Channel(server.peer)
    inbox.channel = channel
    try await channel.follow(inbox.rooms)
    let room = try #require(inbox.active?.room)
    inbox.active?.input.text = "지워질 초안"
    let path = "/api/chat/rooms/g-1/membership"
    await server.stub("DELETE", path, "{}", status: 403)
    await #expect(throws: ChatError.self) { try await inbox.leave(room) }
    #expect(inbox.active?.input.text == "지워질 초안")
    await server.stub("DELETE", path, #"{"result":1}"#)
    try await inbox.leave(room)
    #expect(inbox.active == nil)
    #expect(inbox.rooms.map(\.id) == ["d-2"])
    #expect(channel.subscriptions.count == 1)
    let invite = try #require(RoomInvite("g-1"))
    await server.stub("PUT", path, #"{"result":1}"#)
    try await inbox.join(invite)
    #expect(inbox.active?.room.id == "g-1")
    #expect(inbox.active?.input.text == "")
    #expect(channel.subscriptions.count == 2)
}

@Test func searchProfileAndRoomDetails() async throws {
    let server = Fixture()
    let api = try await server.session()
    await server.stub("GET", "/api/member/search", """
        {"result":10,"list":[{"id":42,"name":"나","profile":""},
          {"id":9,"name":"소연","profile":"/img/test.jpg"}],"nextBeforeId":9}
        """)
    let people = try await api.searchMembers(" 소연 ")
    #expect(people.list.count == 1)
    #expect(people.nextBeforeId == 9)
    let hit = try #require(people.list.first)
    await server.stub("GET", "/api/member/search", #"{"result":10,"list":[],"nextBeforeId":null}"#)
    let tail = try await api.searchMembers("소연", beforeId: people.nextBeforeId)
    #expect(tail.nextBeforeId == nil)
    #expect(await server.requests.last?.url?.query?.contains("beforeId=9") == true)
    let page = """
        <html><body><div data-member-email="peer&#43;room@example.invalid">
        <div id="studio-profile-card" data-owner="9"></div></div></body></html>
        """
    await server.stub("GET", "/member/search/detail", page)
    let person = try await api.resolveMember(hit)
    #expect(await server.requests.last?.url?.query == "id=9")
    #expect(person.email == "peer+room@example.invalid")
    await server.stub("GET", "/member/search/detail", page.replacingOccurrences(of: "owner=\"9\"", with: "owner=\"7\""))
    await #expect(throws: ChatError.self) { try await api.resolveMember(hit) }
    #expect(person.number == 9)
    #expect(person.profile == "/img/test.jpg")
    await server.stub("GET", "/api/mobile/profile", #"{"followers":7,"following":8,"canTransfer":false}"#)
    let stats = try await api.profile(person)
    #expect(stats.followers == 7 && stats.following == 8)
    #expect(await server.requests.last?.url?.absoluteString.contains("peer%2Broom") == true)
    await server.stub("GET", "/api/mobile/profile", "", status: 403)
    await #expect(throws: ChatError.self) { try await api.profile(person) }
}
