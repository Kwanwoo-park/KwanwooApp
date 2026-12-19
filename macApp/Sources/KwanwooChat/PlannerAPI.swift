import Foundation

enum Field: Encodable, Sendable {
    case text(String), number(Int), flag(Bool), list([String]), null

    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .text(let v): try c.encode(v)
        case .number(let v): try c.encode(v)
        case .flag(let v): try c.encode(v)
        case .list(let v): try c.encode(v)
        case .null: try c.encodeNil()
        }
    }
}

enum KoreaTime {
    static let zone = TimeZone(identifier: "Asia/Seoul")!
    static func stamp(_ date: Date, timeOnly: Bool = false) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = timeOnly ? "HH:mm" : "yyyy-MM-dd'T'HH:mm"
        return formatter.string(from: date)
    }

    static func date(_ stamp: String) -> Date? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = stamp.count == 5 ? "HH:mm" : "yyyy-MM-dd'T'HH:mm"
        return formatter.date(from: String(stamp.prefix(16)))
    }
}

extension String {
    var shortStamp: String { String(prefix(16)).replacingOccurrences(of: "T", with: " ") }
}

enum Placement: String, Codable, CaseIterable {
    case standard = "NORMAL", pinned = "PINNED", archived = "ARCHIVED"
    var title: String {
        switch self {
        case .standard: "일반"
        case .pinned: "상단 고정"
        case .archived: "보관"
        }
    }
}

struct RoomSettings: Decodable {
    let roomId: String
    var placement: Placement
    var bypassQuiet: Bool
    var notice: String?
    var noticeId: String?
}

struct QuietHours: Decodable, Equatable {
    var start: String?
    var end: String?

    func contains(_ time: String) -> Bool {
        guard let start, let end, start != end else { return false }
        return start < end ? start <= time && time < end : start <= time || time < end
    }
}

struct ScheduleEntry: Decodable, Identifiable {
    let id, roomId, body, at: String
    let failed: Bool
}

struct Agenda: Decodable {
    let quiet: QuietHours
    let pending: [ScheduleEntry]
}

struct Poll: Decodable, Identifiable {
    let id: Int
    let title: String
    let options: [String]
    let counts: [Int]
    let myChoice: Int?
    let endsAt: String
    let closed: Bool
    func winner(_ index: Int) -> Bool {
        closed && counts.indices.contains(index) && counts[index] > 0 && counts[index] == counts.max()
    }
}

struct RoomPlan: Decodable {
    struct Candidate: Decodable, Identifiable { let id, text: String }
    let messages: [Candidate]
    let polls: [Poll]
    let canConfirm: [Int]
}

struct TeamTask: Decodable, Identifiable {
    let id, assigneeId, revision: Int
    let body, assignee, state: String
    let due: String?
    let editable, removable: Bool
    let meetingId: Int?
}

struct Meeting: Decodable, Identifiable {
    struct Attendance: Decodable { let name, answer: String; let mine: Bool }
    let id, revision: Int
    let title, at: String
    let notes: String?
    let manager, repeatable: Bool
    let replies: [Attendance]
}

extension ChatAPI {
    @discardableResult
    func write(_ path: String, method: String = "POST", fields: [String: Field]) async throws -> Reply {
        try await request(path, method: method, json: JSONEncoder().encode(fields))
    }

    func organizerRooms() async throws -> [RoomSettings] { try await call("/api/organizer/rooms") }
    func agenda() async throws -> Agenda { try await call("/api/organizer") }
    func plan(_ room: String) async throws -> RoomPlan { try await call("/api/organizer/rooms/\(key(room))") }

    func settings(_ room: String, placement: Placement? = nil, bypass: Bool? = nil) async throws {
        var body = [String: Field]()
        body["placement"] = placement.map { .text($0.rawValue) }
        body["bypassQuiet"] = bypass.map(Field.flag)
        try await write("/api/organizer/rooms/\(key(room))/settings", fields: body)
    }

    func quiet(_ hours: QuietHours) async throws {
        guard hours.start == nil && hours.end == nil || hours.start != hours.end else {
            throw ChatError.rejected(400, "시작과 종료 시각을 다르게 설정해 주세요.")
        }
        try await write("/api/organizer/quiet", fields: [
            "start": hours.start.map(Field.text) ?? .null, "end": hours.end.map(Field.text) ?? .null
        ])
    }

    func push(room: String? = nil, enabled: Bool? = nil) async throws -> Bool {
        struct Preference: Decodable { let enabled: Bool }
        let suffix = try room.map { "rooms/\(try key($0))/mute" } ?? "preview"
        let path = "/api/mobile/push/" + suffix
        let reply: Reply
        if let enabled { reply = try await write(path, method: "PUT", fields: ["enabled": .flag(enabled)]) }
        else { reply = try await request(path) }
        return try JSONDecoder().decode(Preference.self, from: reply.data).enabled
    }

    func schedule(_ room: String, text: String, at: Date) async throws {
        guard (1...255).contains(text.trimmed.utf16.count),
              KoreaTime.stamp(at) > KoreaTime.stamp(Date()) else {
            throw ChatError.rejected(400, "미래 시각과 1~255자의 메시지를 입력하세요.")
        }
        try await request("/api/organizer/rooms/\(key(room))/schedule",
                          body: ["body": text.trimmed, "at": KoreaTime.stamp(at)])
    }

    func cancelSchedule(_ id: String) async throws {
        try await request("/api/organizer/cancel/\(key(id))", body: [:])
    }

    func notice(_ room: String, message: String?) async throws {
        try await request("/api/organizer/rooms/\(key(room))/notice", body: ["id": message ?? ""])
    }

    func announcement(_ room: String, body: String) async throws {
        try await request("/api/studio/rooms/\(key(room))/notice", body: ["body": body.trimmed], method: "PUT")
    }

    func delegate(_ room: String, role: String, member: Int?) async throws {
        try await write("/api/studio/rooms/\(key(room))/roles", method: "PUT",
                        fields: ["role": .text(role), "member": member.map(Field.number) ?? .null])
    }

    func makePoll(_ room: String, title: String, options: [String], hours: Int) async throws {
        let choices = options.map(\.trimmed)
        guard (1...100).contains(title.trimmed.utf16.count), (2...5).contains(choices.count),
              choices.allSatisfy({ (1...80).contains($0.utf16.count) }),
              Set(choices).count == choices.count, [1, 24, 168].contains(hours) else {
            throw ChatError.rejected(400, "질문과 중복 없는 선택지 2~5개를 확인하세요.")
        }
        try await write("/api/chat/rooms/\(key(room))/polls", fields: [
            "title": .text(title.trimmed), "options": .list(choices), "durationHours": .number(hours)])
    }

    func vote(_ room: String, id: Int, index: Int) async throws {
        try await write("/api/chat/rooms/\(key(room))/polls/\(id)/vote",
                        method: "PUT", fields: ["optionIndex": .number(index)])
    }

    func confirm(_ room: String, poll: Int, option: Int, at: Date) async throws {
        try await write("/api/organizer/rooms/\(key(room))/meeting",
                        fields: ["pollId": .number(poll), "option": .number(option), "at": .text(KoreaTime.stamp(at))])
    }

    func meetings(_ room: String, page: Int) async throws -> [Meeting] {
        try await call("/api/studio/rooms/\(key(room))/meetings", query: ["page": String(page)])
    }

    func attend(_ room: String, meeting: Int, answer: String) async throws {
        try await request("/api/studio/rooms/\(key(room))/meetings/\(meeting)/attendance",
                          query: ["answer": answer], method: "PUT")
    }

    func repeatMeeting(_ room: String, meeting: Int, weeks: Int) async throws {
        try await request("/api/studio/rooms/\(key(room))/meetings/\(meeting)/repeat",
                          query: ["weeks": String(weeks)], method: "POST")
    }

    func editMeeting(_ room: String, meeting: Meeting, notes: String, at: Date?) async throws {
        var fields: [String: Field] = ["revision": .number(meeting.revision), "notes": .text(notes)]
        if let at, meeting.manager { fields["at"] = .text(KoreaTime.stamp(at)) }
        try await write("/api/studio/rooms/\(key(room))/meetings/\(meeting.id)", method: "PUT", fields: fields)
    }

    func saveTask(_ room: String, task: TeamTask?, text: String, assignee: Int, due: String?, state: String,
                  meeting: Int?, requestID: UUID) async throws {
        var fields: [String: Field] = ["body": .text(text.trimmed), "assignee": .number(assignee),
                                       "due": due.map(Field.text) ?? .null]
        if let task {
            fields["revision"] = .number(task.revision)
            fields["state"] = .text(state)
            try await write("/api/studio/tasks/\(task.id)", method: "PATCH", fields: fields)
        } else {
            fields["key"] = .text(requestID.uuidString.lowercased())
            fields["meetingId"] = meeting.map(Field.number)
            try await write("/api/studio/rooms/\(key(room))/tasks", fields: fields)
        }
    }

    func deleteTask(_ id: Int) async throws {
        try await request("/api/studio/tasks/\(id)", method: "DELETE")
    }
}
