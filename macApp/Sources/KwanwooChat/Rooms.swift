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

    func searchMembers(_ name: String) async throws -> [Member] {
        struct Matches: Decodable { let list: [Member] }
        let response: Matches = try await call("/api/member/search", query: ["name": name.trimmed])
        return response.list.filter { $0.email != member.email }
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
