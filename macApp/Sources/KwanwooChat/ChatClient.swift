import Foundation
import Observation

struct ClientEvent: Decodable, Sendable {
    let cursor: Int64
    let roomId, action: String
    let id, actor: String?
    let mine: Bool
}
struct ChangePage: Decodable, Sendable {
    let nextCursor: Int64
    let hasMore, reset: Bool
    let events: [ClientEvent]
}
struct ChatDevice: Codable, Identifiable, Sendable {
    let id, platform, os, version: String
    var label: String
    var messages, calls, online, current: Bool
}
struct ActiveCall: Decodable, Identifiable, Sendable {
    let id: String
    let video, takeover: Bool
    let joined: [String]
}
struct CloudCall: Decodable, Identifiable, Sendable {
    let id, roomId, outcome: String
    let video, outgoing: Bool
    let startedAt: Int64
    let answeredAt, endedAt: Int64?
    let transfers, recoveries: Int
    let rttMs: Int?
    let lossPercent: Double?
    var title: String {
        ["MISSED":"부재중", "CANCELED":"발신 취소", "UNANSWERED":"응답 없음", "REJECTED":"거절",
         "DISCONNECTED":"연결 끊김", "ENDED":"종료", "DIALING":"발신 중", "INVITED":"수신 중", "ACTIVE":"통화 중"][outcome] ?? outcome
    }
}
struct CloudDraft: Codable, Sendable {
    var content = ""
    var revision: Int64 = 0
}
struct ChatRelease: Decodable, Sendable {
    let latest, minimum, notes, url, maintenance: String
    var notice: String {
        let current = ChatClient.version
        let update = current.compare(minimum, options: .numeric) == .orderedAscending ? "필수 업데이트 \(minimum)" :
            current.compare(latest, options: .numeric) == .orderedAscending ? "새 버전 \(latest)" : ""
        return [maintenance, update].filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

@MainActor @Observable
final class ChatClient {
    nonisolated static let version = "0.21.0"
    let api: ChatAPI
    private let preferences: UserDefaults?
    private let key: String
    private var cursor: Int64? { didSet { preferences?.set(cursor, forKey: key) } }
    private var recovering = false
    private var again = false
    private var registration = 0
    private var lastTyping = Date.distantPast
    var devices = [ChatDevice]()
    var release: ChatRelease?
    var indicator = ""
    private var indicatorRoom = ""
    private var sequence = 0
    var enabled = false
    var current: ChatDevice? { devices.first(where: \.current) }
    var diagnostic: String?

    init(api: ChatAPI, preferences: UserDefaults?) {
        self.api = api
        self.preferences = preferences
        key = "chatCursor." + OfflineStore.hash(api.member.email)
        cursor = (preferences?.object(forKey: key) as? NSNumber)?.int64Value
    }

    func bootstrap() async -> Bool {
        do {
            if cursor == nil {
                let page: ChangePage = try await api.call("/api/chat/sync")
                cursor = page.nextCursor
            } else if !enabled {
                let _: ChangePage = try await api.call("/api/chat/sync")
            }
            enabled = true
            return true
        } catch { return false }
    }

    func register(_ inbox: Inbox, setting: ChatDevice? = nil) async throws {
        struct Registration: Encodable {
            var os = ProcessInfo.processInfo.operatingSystemVersionString
            var version = ChatClient.version
            var label: String?
            var messages, calls, online: Bool?
        }
        registration += 1
        let version = registration
        let data = try JSONEncoder().encode(Registration(label: setting?.label, messages: setting?.messages,
                                                         calls: setting?.calls, online: setting?.online))
        let reply = try await api.request("/api/chat/client/devices", method: "PUT", json: data)
        guard version == registration else { return }
        devices = try JSONDecoder().decode([ChatDevice].self, from: reply.data)
        inbox.calls.mediaEvents = true
        inbox.calls.deviceAlerts = current?.calls ?? true
    }

    func monitor(_ inbox: Inbox) async {
        var count = 0
        while !Task.isCancelled && !inbox.expired {
            if !enabled && count > 0, await bootstrap() { inbox.channel?.socket.close() }
            if enabled {
                try? await register(inbox)
                if count % 10 == 0 { release = try? await api.call("/api/chat/client/release") }
                recover(inbox)
            }
            count += 1
            do { try await Task.sleep(for: .seconds(enabled ? 45 : (count == 1 ? 3 : 60))) } catch { return }
        }
    }

    var outbox = [String: [Outgoing]]()
    var failed = Set<String>()
    private var sending: String?
    private var deferred = Date.distantPast
    func left(_ room: String) {
        for row in outbox.removeValue(forKey: room) ?? [] { failed.remove(row.id) }
    }

    func queue(_ chat: Conversation, store: OfflineStore?) {
        let input = chat.input
        let room = chat.room.id
        guard input.canSend, input.text.trimmed.utf16.count <= 255 else { return }
        let id = input.pending.flatMap { $0.message == input.text.trimmed && $0.replyToId == input.reply?.id ? $0.id : nil }
        let item = Outgoing(id: id ?? UUID().uuidString.lowercased(), roomId: room, message: input.text.trimmed,
                            replyToId: input.reply?.id)
        var rows = outbox[room] ?? store?.outbox(room) ?? []
        guard rows.count < 50 else { input.error = "보낼 메시지가 50개입니다. 연결 후 다시 시도하세요."; return }
        if !rows.contains(where: { $0.id == item.id }) { rows.append(item) }
        do { try store?.saveOutbox(rows, room: room) }
        catch { input.error = "전송 대기열을 저장하지 못했습니다."; return }
        outbox[room] = rows
        input.text = ""
        input.reply = nil
        input.pending = nil
    }

    func discard(_ item: Outgoing, store: OfflineStore?) {
        guard item.id != sending else { return }
        let rows = (outbox[item.roomId] ?? []).filter { $0.id != item.id }
        do { try store?.saveOutbox(rows, room: item.roomId) }
        catch { diagnostic = "전송 대기열 저장을 확인하세요."; return }
        outbox[item.roomId] = rows
        failed.remove(item.id)
    }

    func processOutbox(_ inbox: Inbox) async {
        while !Task.isCancelled && !inbox.expired {
            let store = inbox.offline.store
            if let store {
                for room in inbox.rooms where outbox[room.id] == nil {
                    outbox[room.id] = store.outbox(room.id)
                }
            }
            if enabled && inbox.channel != nil && Date() >= deferred {
                for room in inbox.rooms {
                    guard let next = outbox[room.id]?.first, !failed.contains(next.id) else { continue }
                    sending = next.id
                    do {
                        try await api.request("/api/chat/message/outbox", method: "POST", json: JSONEncoder().encode(next))
                        sending = nil
                        discard(next, store: inbox.offline.store)
                        inbox.refreshSoon()
                    } catch ChatError.rejected(let code, _, _) where (400..<500).contains(code) && ![408,429].contains(code) {
                        failed.insert(next.id)
                    } catch {
                        deferred = Date().addingTimeInterval(Double(max(10, (error as? ChatError)?.delay ?? 0)))
                    }
                    sending = nil
                    break
                }
            }
            do { try await Task.sleep(for: .seconds(2)) } catch { return }
        }
    }

    func typing(_ room: String) {
        guard enabled, RoomInvite.valid(room), Date().timeIntervalSince(lastTyping) > 2 else { return }
        lastTyping = .now
        Task { _ = try? await api.request("/api/chat/rooms/\(room)/typing", body: [:]) }
    }

    func hint(_ room: String) -> String { indicatorRoom == room ? indicator : "" }

    private func show(_ text: String, room: String) {
        indicatorRoom = room
        indicator = text
        sequence += 1
        Task { [sequence] in
            try? await Task.sleep(for: .seconds(4))
            if self.sequence == sequence { indicator = "" }
        }
    }

    func received(_ event: ClientEvent, inbox: Inbox) {
        let room = event.roomId
        if event.action == "CALL_TAKEN" { inbox.calls.taken(event.id) }
        if let chat = inbox.active, chat.room.id == room {
            if event.action == "TYPING" { show((event.actor ?? "상대방") + "님이 입력 중…", room: room) }
            if event.action == "READ", !event.mine {
                show((event.actor ?? "상대방") + "님이 읽었습니다", room: room)
            }
            if event.action == "DRAFT" { show("서버 초안이 변경되었습니다", room: room) }
            if let id = event.id, let sent = [chat.input.pending, chat.input.pendingPhoto].compactMap({ $0 }).first(where: { $0.id == id }) {
                if event.action == "SEND_FAILED" { chat.input.error = "전송하지 못했습니다. 내용을 확인하고 다시 시도하세요." }
                if event.action == "ACK" {
                    Task { if let saved = try? await api.receipt(sent) { chat.receive(.posted(saved)) } }
                }
            }
        }
        if event.cursor > (cursor ?? 0) { recover(inbox) }
    }

    func recover(_ inbox: Inbox) {
        guard enabled else { return }
        if recovering { again = true; return }
        recovering = true
        Task {
            defer { recovering = false }
            do {
                repeat {
                    again = false
                    guard let cursor else { return }
                    let page: ChangePage = try await api.call("/api/chat/sync", query: ["cursor": String(cursor)])
                    if page.reset {
                        inbox.offline.store?.clearHistories()
                        await inbox.refresh()
                        if let chat = inbox.active { await chat.resetAfterGap() }
                    }
                    for event in page.events { try await apply(event, inbox: inbox) }
                    self.cursor = page.nextCursor
                    if !page.events.isEmpty { inbox.refreshSoon() }
                    if page.hasMore { again = true }
                } while again && !inbox.expired
                diagnostic = nil
            } catch ChatError.expired { inbox.expired = true }
            catch { diagnostic = "변경 내역을 다시 동기화하는 중입니다." }
        }
    }

    private func apply(_ e: ClientEvent, inbox: Inbox) async throws {
        let chat = inbox.active.flatMap { $0.room.id == e.roomId ? $0 : nil }
        if e.action == "LEFT" { left(e.roomId) }
        guard let id = e.id, RoomInvite.valid(id), RoomInvite.valid(e.roomId) else { return }
        let store = inbox.offline.store
        switch e.action {
        case "HIDDEN", "DELETED_FOR_ALL":
            let change = Change(id: id, action: e.action, message: nil)
            if e.action == "HIDDEN" { chat?.hideRemote(id) }
            else { chat?.receive(.changed(change)) }
            store?.change(change, room: e.roomId)
        case "REACTION":
            if let chat, chat.message(id) != nil, let result = try? await api.reactions(id) {
                chat.setReactions(result, for: id)
            }
        case "UPDATED", "POSTED":
            if e.action == "POSTED" && (chat == nil || chat?.message(id) != nil) { return }
            if chat == nil && store == nil { return }
            do {
                let row = try await api.reference(id, room: e.roomId)
                if e.action == "UPDATED" {
                    store?.change(Change(id: id, action: "UPDATED", message: row.message), room: e.roomId)
                }
                if e.action == "POSTED" || chat?.message(id) != nil { chat?.receive(.posted(row)) }
            } catch ChatError.rejected(let status, _, _) where [400, 403, 404, 410].contains(status) {
                store?.change(Change(id: id, action: "HIDDEN", message: nil), room: e.roomId)
            }
        default: break
        }
    }
}
