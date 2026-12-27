import Foundation

enum DeleteScope: String, Decodable {
    case personal = "ME", everyone = "ALL"
}

struct Reactions: Decodable, Sendable {
    static let choices = ["👍", "❤️", "😂", "😮", "😢", "👏"]
    let counts: [String: Int]
    let mine: String?
}

struct MessageLink: Decodable, Identifiable, Sendable {
    let id: String
    let text: String
    let room: String?
    let folder: String?
    let sentAt: String?
}

struct RoomInfo: Decodable, Sendable {
    struct Person: Decodable, Identifiable { let id: Int; let name: String }
    let pins: [MessageLink]
    let members: [Person]
    let announcement: String?
    let hostId: Int?
    let deputyId: Int?
    let canDelegate: Bool?
    let host: Bool?
    let tasks: [TeamTask]?
}

enum ReportReason: String, CaseIterable {
    case spam = "SPAM", abuse = "ABUSE", hate = "HATE", sexual = "SEXUAL"
    case fraud = "FRAUD", personal = "PERSONAL_INFO", copyright = "COPYRIGHT", other = "ETC"

    var title: String {
        switch self {
        case .spam: "스팸·광고"
        case .abuse: "욕설·괴롭힘"
        case .hate: "혐오 표현"
        case .sexual: "성적 콘텐츠"
        case .fraud: "사기"
        case .personal: "개인정보 노출"
        case .copyright: "저작권 침해"
        case .other: "기타"
        }
    }
}

private struct Mutation: Decodable {
    let result: String
    let scope: DeleteScope?
    let event: Change?
}

private struct Reference: Decodable {
    let message: Message
    let img: [String: [ImageRecord]]?
}
private struct CreatedItem: Decodable { let result: Int }

extension ChatAPI {
    func key(_ value: String) throws -> String {
        guard RoomInvite.valid(value) else {
            throw ChatError.invalidResponse
        }
        return value
    }

    func edit(_ id: String, text: String) async throws -> Change {
        let result: Mutation = try await call("/api/chat/message/\(key(id))", body: ["message": text], method: "PATCH")
        guard result.result == id, let event = result.event, event.id == id,
              event.action == "UPDATED", event.message != nil else { throw ChatError.invalidResponse }
        return event
    }

    func delete(_ id: String, scope: DeleteScope) async throws -> Change? {
        let result: Mutation = try await call("/api/chat/message/\(key(id))",
                                               query: ["scope": scope.rawValue], method: "DELETE")
        guard result.result == id, result.scope == scope else { throw ChatError.invalidResponse }
        if scope == .personal { return nil }
        guard let event = result.event, event.id == id,
              event.action == "DELETED_FOR_ALL" else { throw ChatError.invalidResponse }
        return event
    }

    func reference(_ id: String, room: String) async throws -> Message {
        let response: Reference = try await call("/api/chat/message/\(key(id))/reference", query: ["roomId": room])
        guard response.message.id == id else { throw ChatError.invalidResponse }
        return response.message.withPhotos(response.img)
    }

    func reactions(_ id: String, set emoji: String? = nil) async throws -> Reactions {
        try await call("/api/studio/reactions/chat/\(key(id))", query: emoji.map { ["emoji": $0] } ?? [:],
                       method: emoji == nil ? "GET" : "PUT")
    }

    func pin(_ id: String, pinned: Bool) async throws {
        try await request("/api/studio/pins/\(key(id))", query: ["pinned": String(pinned)], method: "PUT")
    }

    func info(_ room: String) async throws -> RoomInfo {
        try await call("/api/studio/rooms/\(key(room))")
    }

    func bookmark(_ id: String, folder: String?) async throws {
        try await request("/api/studio/saved/\(key(id))", body: folder.map { ["body": $0.trimmed] },
                          method: folder == nil ? "DELETE" : "PUT")
    }

    func saved(_ query: String, page: Int) async throws -> [MessageLink] {
        try await call("/api/studio/saved", query: ["query": query.trimmed, "page": String(page)])
    }

    func search(room: String, text: String, page: Int, from: String?, to: String?) async throws -> ([MessageLink], Bool) {
        var params = ["roomId": room, "query": text.trimmed, "page": String(page)]
        params["from"] = from
        params["to"] = to
        let result = try await request("/api/chat/messages/search", query: params)
        return (try JSONDecoder().decode([MessageLink].self, from: result.data), result.hasNext)
    }

    func addTask(_ id: String, room: String, text: String, due: String?, start: String? = nil) async throws {
        try TodoSchedule.validate(start: start, due: due, recurring: false)
        var body = ["messageId": id, "roomId": room, "content": text.trimmed]
        body["startDate"] = start
        body["dueDate"] = due
        let created: CreatedItem = try await call("/api/todo", body: body)
        guard created.result > 0 else { throw ChatError.invalidResponse }
    }

    func report(_ message: Message, reason: ReportReason, detail: String, description: String) async throws {
        var body = ["targetType": "CHAT_MESSAGE", "targetId": message.id, "snapshot": message.text,
                    "reason": reason.rawValue, "description": description.trimmed]
        if reason == .other { body["reasonDetail"] = detail.trimmed }
        let created: CreatedItem = try await call("/api/report", body: body)
        guard created.result > 0 else { throw ChatError.invalidResponse }
    }
}
