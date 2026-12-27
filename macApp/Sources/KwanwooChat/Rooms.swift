import Foundation

struct RoomInvite {
    let id: String

    init?(_ input: String) {
        let value = input.trimmed
        if Self.valid(value) {
            id = value
            return
        }
        guard value.utf8.count <= 2048, let parts = URLComponents(string: value),
              parts.scheme?.lowercased() == "https", let host = parts.host?.lowercased(),
              host == ChatAPI.host || host == "kwanwoo.site",
              parts.user == nil, parts.password == nil, parts.port == nil || parts.port == 443,
              parts.path == "/chat/chatRoom" else { return nil }
        let items = parts.queryItems?.filter { $0.name == "roomId" }
        guard items?.count == 1, let code = items?.first?.value, Self.valid(code) else { return nil }
        id = code
    }

    static func valid(_ id: String) -> Bool {
        id.range(of: #"\A[a-zA-Z0-9_-]{1,128}\z"#, options: .regularExpression) != nil
    }

    var link: URL { URL(string: "https://\(ChatAPI.host)/chat/chatRoom?roomId=\(id)")! }
}

struct ProfileStats: Decodable {
    let followers: Int
    let following: Int
}

struct MemberSearchHit: Decodable, Identifiable, Sendable {
    let id: Int
    let name: String
    let profile: String?
}

struct MemberSearchPage: Decodable, Sendable {
    let result: Int
    let list: [MemberSearchHit]
    let nextBeforeId: Int?
}

extension ChatAPI {
    func createGroup(_ name: String) async throws -> String {
        struct CreatedRoom: Decodable { let result: Int; let roomId: String }
        guard (1...80).contains(name.trimmed.utf16.count) else {
            throw ChatError.rejected(400, "단체방 이름은 1~80자로 입력해 주세요.")
        }
        let value: CreatedRoom = try await call("/api/chat/createRoom", query: ["name": name.trimmed], method: "POST")
        guard value.result > 0, RoomInvite.valid(value.roomId) else { throw ChatError.invalidResponse }
        return value.roomId
    }

    func membership(_ room: String, join: Bool) async throws {
        struct Result: Decodable { let result: Int }
        let value: Result = try await call("/api/chat/rooms/\(key(room))/membership", method: join ? "PUT" : "DELETE")
        guard value.result == 1 else { throw ChatError.invalidResponse }
    }

    func searchMembers(_ name: String, beforeId: Int? = nil) async throws -> MemberSearchPage {
        guard (1...255).contains(name.trimmed.utf16.count) else {
            throw ChatError.rejected(400, "회원 이름을 1~255자로 입력해 주세요.")
        }
        var query = ["name": name.trimmed]
        if let beforeId {
            guard beforeId > 0 else { throw ChatError.invalidResponse }
            query["beforeId"] = String(beforeId)
        }
        let page: MemberSearchPage = try await call("/api/member/search", query: query)
        guard page.result == 10, page.list.allSatisfy({ $0.id > 0 }) else { throw ChatError.invalidResponse }
        if let next = page.nextBeforeId, next <= 0 || (beforeId.map { next >= $0 } ?? false) {
            throw ChatError.invalidResponse
        }
        return MemberSearchPage(result: page.result, list: page.list.filter { $0.id != member.number },
                                nextBeforeId: page.nextBeforeId)
    }

    func resolveMember(_ hit: MemberSearchHit) async throws -> Member {
        guard hit.id > 0, hit.id != member.number else { throw ChatError.invalidResponse }
        let reply = try await request("/member/search/detail", query: ["id": String(hit.id)])
        // The web profile checks visibility before providing the target for email-based actions.
        let page = try XMLDocument(data: reply.data, options: [.documentTidyHTML, .nodeLoadExternalEntitiesNever])
        let owner = try page.nodes(forXPath: "//div[@id='studio-profile-card']/@data-owner").first?.stringValue
        let email = try page.nodes(forXPath: "//div/@data-member-email").first?.stringValue?.nonempty
        guard owner == String(hit.id), let email, email != member.email else { throw ChatError.invalidResponse }
        return Member(email: email, name: hit.name, profile: hit.profile, number: hit.id)
    }

    func profile(_ member: Member) async throws -> ProfileStats {
        try await call("/api/mobile/profile", query: ["email": member.email])
    }
}

extension Inbox {
    func createGroup(_ name: String) async throws {
        let id = try await api.createGroup(name)
        try await openJoined(id)
    }

    func join(_ invite: RoomInvite) async throws {
        try await api.membership(invite.id, join: true)
        try await openJoined(invite.id)
    }

    private func openJoined(_ id: String) async throws {
        await refresh()
        guard let row = rooms.first(where: { $0.id == id }) else {
            throw ChatError.rejected(409, "참여를 완료했습니다. 채팅방 목록을 새로고침해 주세요.")
        }
        select(row)
    }

    func person(_ email: String?, in room: Room) -> Member? {
        guard let email else { return nil }
        if email == api.member.email { return api.member }
        return (rooms.first(where: { $0.id == room.id }) ?? room).participants?.first { $0.email == email }
    }
}
