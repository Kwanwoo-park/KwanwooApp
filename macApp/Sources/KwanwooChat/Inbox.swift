import CryptoKit
import Foundation
import Observation

@MainActor @Observable
final class Inbox {
    let api: ChatAPI
    let planner: Planner
    let calls: CallCenter
    let offline: Offline
    let client: ChatClient
    var rooms = [Room]()
    var loading = false
    var listError: String?
    var active: Conversation?
    var channel: Channel?
    var connectionStatus = "연결 중"
    var expired = false
    var foregroundRoom: String?
    var minimized = false
    var notify: ((Room, Message) -> Void)?
    private var recentIDs = [String]()
    private var previewIDs = [String: String]()
    private var scheduledRefresh: Task<Void, Never>?
    private var drafts = [String: Composer]()
    private let preferences: UserDefaults?
    private static let previewKey = "hiddenMessagePreviews"
    private var hiddenPreviews: Set<String>
    private var hiddenIDs = [String: Set<String>]()
    private var listVersion = 0

    init(api: ChatAPI, preferences: UserDefaults? = nil) {
        self.api = api
        client = ChatClient(api: api, preferences: preferences)
        planner = Planner(api: api)
        calls = CallCenter(api: api)
        offline = Offline(api.member)
        calls.offline = offline
        self.preferences = preferences
        hiddenPreviews = Set(preferences?.stringArray(forKey: Self.previewKey) ?? [])
    }

    // The room directory returns the same last message to every participant, even
    // after a personal hide. Store only a digest, never account names or chat text.
    private func previewID(_ room: String, _ time: String) -> String {
        // Live timestamps can have more fractional digits than the persisted row.
        let stamp = String(time.prefix(19)) + (time.dropFirst(20) + "000").prefix(3)
        let key = "\(api.member.email)\0\(room)\0\(stamp)"
        return Data(SHA256.hash(data: Data(key.utf8))).base64EncodedString()
    }

    func refresh() async {
        listVersion += 1
        let version = listVersion
        let previousIDs = previewIDs
        loading = true
        defer { if listVersion == version { loading = false } }
        do {
            let updated = try await api.rooms()
            guard version == listVersion else { return }
            let live = Dictionary(uniqueKeysWithValues: rooms.map { ($0.id, $0) })
            var rows = updated.map { room in
                var row = room
                if let current = live[room.id], previewIDs[room.id] != previousIDs[room.id],
                   (current.lastChatTime ?? "") >= (room.lastChatTime ?? "") {
                    // The socket delivered a newer message while the directory was in flight.
                    row.lastChatTime = current.lastChatTime
                    row.lastMessage = current.lastMessage
                    row.unreadCount = current.unreadCount
                } else if live[room.id]?.lastChatTime != room.lastChatTime {
                    previewIDs[room.id] = nil
                }
                if let stamp = row.lastChatTime, hiddenPreviews.contains(previewID(room.id, stamp)) {
                    row.lastMessage = "내 대화에서 숨긴 메시지입니다."
                }
                return row
            }
            if previousIDs != previewIDs { rows.sort { ($0.lastChatTime ?? "") > ($1.lastChatTime ?? "") } }
            rooms = rows
            let joined = Set(rooms.map(\.id))
            for id in live.keys where !joined.contains(id) { calls.left(id); client.left(id) }
            calls.pruneHistory(joined)
            offline.store?.prune(keeping: rows.map(\.id))
            listError = nil
            if let current = active, !rooms.contains(where: { $0.id == current.room.id }) {
                select(nil)
                listError = "참여 중인 채팅방이 아닙니다."
            }
            for id in drafts.keys.filter({ !joined.contains($0) }) {
                drafts.removeValue(forKey: id)?.unbind()
            }
            if let channel {
                do { try await channel.follow(rooms) }
                catch { if !Task.isCancelled { channel.socket.close() } }
            }
        } catch ChatError.expired {
            expired = true
        } catch {
            if !Task.isCancelled && version == listVersion { listError = errorText(error) }
        }
    }

    func direct(_ email: String) async throws {
        do {
            let id = try await api.direct(email: email)
            await refresh()
            guard let room = rooms.first(where: { $0.id == id }) else { throw ChatError.invalidResponse }
            select(room)
        } catch ChatError.expired {
            expired = true
            throw ChatError.expired
        }
    }

    func leave(_ room: Room) async throws {
        try await api.membership(room.id, join: false)
        calls.left(room.id)
        client.left(room.id)
        if active?.room.id == room.id { select(nil) }
        drafts.removeValue(forKey: room.id)?.unbind()
        previewIDs[room.id] = nil
        rooms.removeAll { $0.id == room.id }
        offline.store?.prune(keeping: rooms.map(\.id))
        listVersion += 1
        loading = false
        if let channel {
            do { try await channel.follow(rooms) }
            catch { channel.socket.close() }
        }
    }

    func select(_ room: Room?) {
        guard active?.room.id != room?.id else { return }
        if let current = active {
            current.stop()
            drafts[current.room.id] = current.input
            foregroundRoom = nil
        }
        active = room.map { room in
            let input = drafts.removeValue(forKey: room.id) ?? Composer()
            input.bind(offline, room: room.id)
            return Conversation(room: room, inbox: self, input: input, hidden: hiddenIDs[room.id] ?? [])
        }
    }

    func activateOffline() async {
        await offline.open(create: true)
        offline.store?.saveCalls(calls.history)
        for (room, rows) in client.outbox where !rows.isEmpty { try? offline.store?.saveOutbox(rows, room: room) }
        for input in drafts.values { input.persist(files: true) }
        if let active {
            active.input.persist(files: true)
            active.saveHistory()
        }
    }

    func hidePreview(_ message: Message, in room: String) {
        hiddenIDs[room, default: []].insert(message.id)
        let id = previewID(room, message.registerTime)
        hiddenPreviews.insert(id)
        preferences?.set(Array(hiddenPreviews), forKey: Self.previewKey)
        guard let index = rooms.firstIndex(where: { $0.id == room }),
              rooms[index].lastChatTime.map({ previewID(room, $0) == id }) ?? true else { return }
        rooms[index].lastMessage = "내 대화에서 숨긴 메시지입니다."
    }

    func openMessage(room id: String, message: String) throws {
        guard let room = rooms.first(where: { $0.id == id }) else {
            throw ChatError.rejected(404, "현재 참여 중인 채팅방이 아닙니다.")
        }
        select(room)
        active?.destination = MessageDestination(id: message)
    }

    func updatePreview(_ room: String, _ message: Message) {
        guard let index = rooms.firstIndex(where: { $0.id == room }),
              (rooms[index].lastChatTime ?? "") <= message.registerTime else { return }
        var row = rooms.remove(at: index)
        previewIDs[room] = message.id
        row.lastChatTime = message.registerTime
        row.lastMessage = message.text
        rooms.insert(row, at: 0)
    }

    func refreshSoon() {
        guard scheduledRefresh == nil else { return }
        scheduledRefresh = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(450))
            guard let self, !Task.isCancelled else { return }
            scheduledRefresh = nil
            await refresh()
        }
    }

    // Only the room displayed in the window advances read state. Other subscriptions
    // update their sidebar rows without loading their history or marking them read.
    func route(_ frame: Frame, from client: Channel) throws {
        guard let subscription = frame.subscription else { return }
        if subscription == "updates" {
            if let event = try? JSONDecoder().decode(ClientEvent.self, from: frame.body) {
                self.client.received(event, inbox: self)
            }
            return
        }
        if subscription == "calls" {
            if let signal = CallSignal.decode(frame) { calls.receive(signal) }
            return
        }
        if subscription == "limits" {
            if let event = try Event.decode(frame, room: active?.room.id ?? "", subscription: subscription) {
                if case .limited(_, let seconds) = event { calls.window.pause(seconds) }
                active?.receive(event)
            }
            return
        }
        guard let room = client.subscriptions[subscription], let row = rooms.first(where: { $0.id == room }),
              let event = try Event.decode(frame, room: room, subscription: subscription) else { return }
        let chat = active.flatMap { $0.room.id == room ? $0 : nil }
        switch event {
        case .pollUpdated: chat?.receive(event)
        case .posted(let message):
            let eventID = room + "/" + message.id
            guard hiddenIDs[room]?.contains(message.id) != true, !recentIDs.contains(eventID) else { return }
            recentIDs.append(eventID)
            if recentIDs.count > 512 { recentIDs.removeFirst() }
            let existing = chat?.message(message.id) != nil
            if chat == nil, message.sender == api.member.email {
                drafts[room]?.confirm(message)
            }
            chat?.receive(event)
            guard message.actionable else { refreshSoon(); return }
            if chat == nil { updatePreview(room, message) }
            guard !existing, message.sender != api.member.email, foregroundRoom != room,
                  let index = rooms.firstIndex(where: { $0.id == room }) else { return }
            if (row.lastChatTime ?? "") < message.registerTime {
                rooms[index].unreadCount = (rooms[index].unreadCount ?? 0) + 1
            }
            notify?(rooms[index], message)
        case .changed(let change):
            chat?.receive(event)
            if chat == nil { offline.store?.change(change, room: room) }
            if let draft = drafts[room], var reply = draft.reply, reply.id == change.id {
                if change.action == "DELETED_FOR_ALL" { draft.reply = nil }
                else if let text = change.message { reply.message = text; draft.reply = reply }
            }
            if chat == nil, previewIDs[room] == change.id,
               let index = rooms.firstIndex(where: { $0.id == room }) {
                rooms[index].lastMessage = change.action == "UPDATED" ? change.message : "삭제된 메시지입니다."
            }
            if chat == nil || change.action == "DELETED_FOR_ALL" { refreshSoon() }
        case .limited: break
        }
    }

    // Keep a single transport while switching rooms. The server limits new handshakes per minute.
    func listen() async {
        var delay = 7
        while !Task.isCancelled && !expired {
            do {
                let socket = try await api.socket()
                defer { socket.close() }
                try await withTaskCancellationHandler {
                    let client = Channel(socket)
                    try await client.connect()
                    try await client.subscribeToCalls()
                    if self.client.enabled {
                        try await socket.write("SUBSCRIBE\nid:updates\ndestination:/user/queue/chat-events\nack:auto\n\n\0")
                        self.client.recover(self)
                    }
                    try Task.checkCancellation()
                    channel = client
                    defer { if channel === client { channel = nil } }
                    try await client.follow(rooms)
                    delay = 7
                    let keepAlive = Task {
                        while !Task.isCancelled {
                            try await Task.sleep(for: .seconds(25))
                            socket.ping()
                        }
                    }
                    defer { keepAlive.cancel() }
                    while !Task.isCancelled {
                        let frame = try await client.next()
                        try route(frame, from: client)
                    }
                } onCancel: { socket.close() }
            } catch ChatError.expired {
                expired = true
                return
            } catch {
                guard !Task.isCancelled else { return }
                delay = max(delay, (error as? ChatError)?.delay ?? 0)
                connectionStatus = "연결이 끊어졌습니다. \(delay)초 후 다시 연결합니다."
                do { try await Task.sleep(for: .seconds(delay)) } catch { return }
                delay = min(delay * 2, 30)
                connectionStatus = "다시 연결 중"
                if !loading { await refresh() }
            }
        }
    }
}
