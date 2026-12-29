import Foundation

struct Member: Codable, Sendable, Identifiable {
    let email: String
    let name: String?
    var role: String?
    var profile: String?
    var number: Int?
    enum CodingKeys: String, CodingKey {
        case email, name, role, profile
        case number = "id"
    }
    var id: String { email }
    var admin: Bool { role == "ADMIN" }
    var displayName: String { name?.nonempty ?? email }
}

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
    var nonempty: String? { trimmed.isEmpty ? nil : trimmed }
    // LocalDateTime.toString() can omit seconds or trailing zeros, while the
    // JSON serializer includes seconds. Keep all nine fractional digits.
    var chatSortStamp: String {
        let seconds = count == 16 ? self + ":00" : String(prefix(19))
        return seconds + (dropFirst(20) + "000000000").prefix(9)
    }
    // LocalDateTime values from this server are all on the same clock. Compare
    // them without applying the Mac's time zone to either end of the interval.
    var serverDate: Date? {
        let stamp = (count == 16 ? self + ":00" : self) + "Z"
        return (try? Date(stamp, strategy: .iso8601.time(includingFractionalSeconds: true)))
            ?? (try? Date(stamp, strategy: .iso8601))
    }
    var chatTime: String { count >= 16 ? String(dropFirst(11).prefix(5)) : "" }
}

struct Room: Codable, Identifiable, Sendable {
    let roomId: String
    let name: String
    let groupName: String?
    let participants: [Member]?
    var lastMessage: String?
    var lastChatTime: String?
    var unreadCount: Int?

    var id: String { roomId }
    var title: String { groupName?.nonempty ?? name.nonempty ?? "채팅방" }
    var isGroup: Bool { groupName?.nonempty != nil }
}

struct Message: Codable, Identifiable, Sendable {
    let id: String
    let type: String
    let member: Member?
    let email: String?
    let registerTime: String
    var message: String
    var status: String?
    var edited: Bool?
    var updateTime: String?
    var replyToId: String?
    var sharedBoardId: Int?
    var censored: Bool?
    var editedByAdmin: Bool?
    var deletedByAdmin: Bool?
    var list: [String]?
    var photos: [String] { type == "IMAGE" && !deleted ? list ?? [] : [] }
    var sender: String? { member?.email.nonempty ?? email }
    var deleted: Bool { status == "DELETED_FOR_ALL" }
    var actionable: Bool { !deleted && (type == "TALK" || type == "IMAGE") }
    var author: String { member?.name?.nonempty ?? sender ?? "회원" }
    var moderated: Bool { censored == true || message == "<부적절한 내용이 포함되어 검열되었습니다>" }

    func permitsEdit(by user: Member, now: Date?) -> Bool {
        actionable && type == "TALK" && !moderated && sharedBoardId == nil &&
            (sender == user.email || user.admin) && within(86400, now: now)
    }

    func permitsRemoval(by user: Member, now: Date?) -> Bool {
        actionable && (user.admin || (sender == user.email && within(1800, now: now)))
    }

    private func within(_ seconds: TimeInterval, now: Date?) -> Bool {
        // Older servers may omit the sample. The server enforces both limits on write.
        guard let now, let sent = registerTime.serverDate else { return true }
        return now.timeIntervalSince(sent) < seconds
    }

    var text: String {
        if deleted { return deletedByAdmin == true ? "관리자에 의해 삭제된 메시지입니다." : "삭제된 메시지입니다." }
        return type == "IMAGE" ? "사진을 보냈습니다." : message
    }
}

struct Page: Decodable, Sendable {
    static let limit = 50
    var isFull: Bool { message.count == Self.limit }
    var olderCursor: String? { isFull ? before : nil }

    let message: [Message]
    let hasMore: Bool?
    let before: String?
    var serverTime: String?
    var lastReadId: String?
    var lastReadAt: String?
    var img: [String: [ImageRecord]]?

    var messages: [Message] { message.map { $0.withPhotos(img) } }
}

struct ImageRecord: Decodable, Sendable {
    let imgSrc: String
}

extension Message {
    func withPhotos(_ images: [String: [ImageRecord]]?) -> Message {
        var value = self
        if type == "IMAGE", !deleted, let urls = images?[id] { value.list = urls.map(\.imgSrc) }
        return value
    }
}

struct Outgoing: Codable, Sendable {
    let id: String
    let roomId: String
    let message: String
    var type = "TALK"
    var replyToId: String? = nil
}

struct Change: Decodable, Sendable {
    let id: String
    let action: String
    let message: String?
    var updateTime: String? = nil
    var editedByAdmin: Bool? = nil
    var deletedByAdmin: Bool? = nil
}

// The history API returns newest first. Recovery pages and live events arrive oldest first.
struct Timeline {
    private var records = [String: Message]()
    private var pending = [String: Change]()
    private var changedAt = [String: Int]()
    private(set) var revision = 0
    private(set) var hidden = Set<String>()

    subscript(id: String) -> Message? { records[id] }

    mutating func hide(_ id: String) {
        hidden.insert(id)
        records[id] = nil
        pending[id] = nil
    }

    var ordered: [Message] {
        records.values.sorted { ($0.registerTime, $0.id) < ($1.registerTime, $1.id) }
    }

    mutating func merge(_ batch: [Message], since start: Int? = nil) {
        for var item in batch where !hidden.contains(item.id) {
            let newer = (changedAt[item.id] ?? 0) > (start ?? revision)
            if let previous = records[item.id] {
                if previous.deleted { continue }
                if !item.deleted && (newer || (previous.edited == true && item.edited != true)
                    || (previous.updateTime ?? "") > (item.updateTime ?? "")) { continue }
            }
            if item.deleted {
                item.message = item.text
                item.list = nil
            }
            records[item.id] = item
            if let update = pending.removeValue(forKey: item.id),
               update.action == "DELETED_FOR_ALL" || newer || item.edited != true {
                apply(update)
            }
        }
    }

    mutating func apply(_ update: Change, since start: Int? = nil) {
        guard !hidden.contains(update.id) else { return }
        let deleting = update.action == "DELETED_FOR_ALL"
        if !deleting, let start, (changedAt[update.id] ?? 0) > start { return }
        revision += 1
        changedAt[update.id] = revision
        guard var item = records[update.id] else {
            if pending[update.id]?.action != "DELETED_FOR_ALL" { pending[update.id] = update }
            return
        }
        guard !item.deleted else { return }
        if deleting {
            item.status = "DELETED_FOR_ALL"
            item.deletedByAdmin = update.deletedByAdmin
            item.message = item.text
            item.replyToId = nil
            item.sharedBoardId = nil
            item.list = nil
        } else if update.action == "UPDATED", let text = update.message {
            if let stamp = update.updateTime, let previous = item.updateTime, stamp < previous { return }
            item.message = text
            item.edited = true
            item.editedByAdmin = update.editedByAdmin
        }
        item.updateTime = update.updateTime ?? item.updateTime
        records[item.id] = item
    }
}

enum ChatError: LocalizedError {
    case expired
    case rejected(Int, String, retryAfter: Int = 0)
    case invalidResponse
    case disconnected

    var errorDescription: String? {
        switch self {
        case .expired: "로그인이 만료되었습니다. 다시 로그인해 주세요."
        case let .rejected(_, message, _): message
        case .invalidResponse: "서버 응답을 확인할 수 없습니다."
        case .disconnected: "채팅 연결이 끊어졌습니다."
        }
    }

    var delay: Int {
        if case let .rejected(_, _, seconds) = self { return seconds }
        return 0
    }
}

func errorText(_ error: Error) -> String {
    if let problem = error as? ChatError { return problem.localizedDescription }
    if error is URLError { return "서버에 연결할 수 없습니다. 네트워크를 확인해 주세요." }
    return "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요."
}
