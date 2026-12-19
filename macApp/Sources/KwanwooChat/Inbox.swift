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

@MainActor @Observable
final class Composer {
    @ObservationIgnored private weak var offline: Offline?
    @ObservationIgnored private var roomID: String?
    @ObservationIgnored private var restoring = false
    var referenceToRestore: String?
    var text = "" { didSet { persist() } }
    var reply: Message? { didSet { if reply?.id != oldValue?.id { referenceToRestore = nil; persist() } } }
    var error: String?
    var pending: Outgoing? { didSet { persist() } }
    var pendingPhoto: Outgoing? { didSet { if pendingPhoto?.id != oldValue?.id { persist() } } }
    var attachments = [Attachment]() {
        didSet {
            if !restoring { pendingPhoto = nil; persist(files: true) }
        }
    }
    var importing = false
    var sendingPhoto = false
    var sending = false
    var canSend: Bool { !sending && referenceToRestore == nil && !text.trimmed.isEmpty && text.trimmed.utf16.count <= 255 }

    func bind(_ offline: Offline, room: String) {
        guard roomID == nil else { return }
        roomID = room
        self.offline = offline
        guard let store = offline.store, let draft = store.draft(room) else { return }
        restoring = true
        text = draft.text
        referenceToRestore = draft.replyID
        pending = draft.pending
        pendingPhoto = draft.photo
        guard !draft.pictures.isEmpty else { restoring = false; return }
        importing = true
        Task {
            defer { restoring = false; importing = false; persist(files: true) }
            do {
                let files = try await store.photos(draft.pictures, room: room)
                if draft.photo == nil || pendingPhoto != nil { attachments = files }
            } catch {
                pendingPhoto = nil
                self.error = "첨부한 사진을 복구하지 못했습니다."
            }
        }
    }

    // A photo import can finish after we leave or lose membership.
    func unbind() { offline = nil }

    func persist(files: Bool = false) {
        guard !restoring, let roomID, let store = offline?.store else { return }
        let draft = LocalDraft(text: text, replyID: reply?.id ?? referenceToRestore, pending: pending,
                               photo: pendingPhoto, pictures: attachments.map { $0.id.uuidString })
        store.saveDraft(draft, room: roomID, files: files ? attachments : nil)
    }

    func attach(_ urls: [URL]) async {
        guard !importing, !sending else { return }
        importing = true
        defer { importing = false }
        do {
            let files = try await Attachment.read(urls, remaining: Attachment.limit - attachments.count)
            attachments += files
            error = nil
        } catch { self.error = errorText(error) }
    }

    func confirm(_ message: Message) {
        if message.id == pendingPhoto?.id {
            pendingPhoto = nil
            attachments = []
            guard sendingPhoto else { return }
        } else if message.id == pending?.id {
            if text.trimmed == pending?.message { text = "" }
            if (reply?.id ?? referenceToRestore) == pending?.replyToId {
                reply = nil
                referenceToRestore = nil
            }
            pending = nil
            guard !sendingPhoto else { return }
        } else { return }
        error = nil
        sending = false
    }
}

struct MessageDestination: Equatable {
    let id: String
    let token = UUID()
}

@MainActor @Observable
final class Conversation {
    let room: Room
    var subscription: String { "room-" + room.id }
    let input: Composer
    let api: ChatAPI
    private weak var inbox: Inbox?
    var presentRoom: Room { inbox?.rooms.first(where: { $0.id == room.id }) ?? room }

    func author(of message: Message) -> Member? {
        inbox?.person(message.sender, in: room) ?? message.member
    }
    private var timeline = Timeline()
    private var clockOffset: TimeInterval?
    var serverNow: Date? { clockOffset.map { Date().addingTimeInterval($0) } }
    var reactions = [String: Reactions]()
    var postPreviews = [Int: PostPreview]()
    @ObservationIgnored var visibleMessages = Set<String>()
    @ObservationIgnored private var reactionTimes = [String: Date]()
    @ObservationIgnored private var previewTimes = [Int: Date]()
    var destination: MessageDestination?
    var notice: String?
    private var sending: Task<Void, Never>?
    private var blockedUntil = Date.distantPast
    private var stopped = false
    private var reportedActive = false
    private weak var subscribed: Channel?
    private var loaded = false
    private var lastReadTime: String?
    private var lastReadID: String?
    private var newestOnOpen: (String, String)?
    var pollRevision = 0
    var firstUnreadID: String? {
        guard let stamp = lastReadTime, let limit = newestOnOpen else { return nil }
        return messages.first { item in
            guard item.sender != api.member.email, item.actionable else { return false }
            let time = item.registerTime.chatSortStamp
            return (time, item.id) <= limit &&
                (time > stamp || (time == stamp && lastReadID.map { item.id > $0 } == true))
        }?.id
    }
    var messages = [Message]()
    var connected = false
    var error: String?
    var before: String?
    var loadingOlder = false

    init(room: Room, inbox: Inbox, input: Composer, hidden: Set<String> = []) {
        self.room = room
        self.inbox = inbox
        self.api = inbox.api
        self.input = input
        for id in hidden { timeline.hide(id) }
    }

    func stop() {
        stopped = true
        connected = false
        sending?.cancel()
        input.sending = false
    }

    // The server only offers single-message reaction reads. Bound the request rate
    // and refresh visible messages in oldest-refresh-first order.
    func refreshVisible() async {
        while !Task.isCancelled && !stopped {
            do { try await Task.sleep(for: .milliseconds(650)) } catch { return }
            guard connected else { continue }
            let visible = visibleMessages.compactMap { timeline[$0] }.filter { $0.actionable && !$0.moderated }
            let posts = Set(visible.compactMap(\.sharedBoardId)).filter {
                Date().timeIntervalSince(previewTimes[$0] ?? .distantPast) > 120
            }
            do {
                if !posts.isEmpty {
                    let ids = Array(posts.prefix(100))
                    for id in ids { previewTimes[id] = Date() }
                    let cards = try await api.previews(ids)
                    for id in ids { postPreviews[id] = nil }
                    for card in cards { postPreviews[card.boardId] = card }
                }
                guard let item = visible.min(by: {
                    (reactionTimes[$0.id] ?? .distantPast) < (reactionTimes[$1.id] ?? .distantPast)
                }), Date().timeIntervalSince(reactionTimes[item.id] ?? .distantPast) > 20 else { continue }
                let started = Date()
                reactionTimes[item.id] = started
                let current = try await api.reactions(item.id)
                if reactionTimes[item.id] == started, timeline[item.id]?.actionable == true {
                    reactions[item.id] = current
                }
            } catch ChatError.expired { inbox?.expired = true; return }
            catch { try? await Task.sleep(for: .seconds(max(5, (error as? ChatError)?.delay ?? 0))) }
        }
    }

    func setReactions(_ result: Reactions, for id: String) {
        reactionTimes[id] = Date()
        if timeline[id]?.actionable == true { reactions[id] = result }
    }

    private func loadLatest() async throws -> Page {
        let latest = try await api.page(room.id)
        if let time = latest.serverTime?.serverDate { clockOffset = time.timeIntervalSinceNow }
        if !loaded {
            lastReadTime = latest.lastReadAt?.nonempty?.chatSortStamp
            if latest.lastReadAt == "", (room.unreadCount ?? 0) > 0 { lastReadTime = "" }
            lastReadID = latest.lastReadId
            newestOnOpen = latest.message.map { ($0.registerTime.chatSortStamp, $0.id) }.max(by: <)
            before = latest.message.count == 50 ? latest.before : nil
            loaded = true
        }
        return latest
    }

    // Keep history available if the socket is taking a long time to connect.
    func preview() async {
        guard !loaded else { return }
        error = nil
        do {
            try await Task.sleep(for: .milliseconds(400))
            let start = timeline.revision
            let latest = try await loadLatest()
            merge(latest.messages, since: start)
        } catch { report(error) }
    }

    // Subscribe before reading history. The receiver keeps processing events during the HTTP fetch.
    func sync(_ channel: Channel) async {
        connected = false
        error = nil
        do {
            // A saved message can be fetched before the first page. It is not a reconnect cursor.
            let boundary = loaded ? messages.last?.id : nil
            let start = timeline.revision
            if subscribed !== channel {
                try await channel.subscribe(to: room.id, id: subscription)
                subscribed = channel
            }
            let latest = try await loadLatest()
            if var cursor = boundary, latest.message.count == 50, !latest.message.contains(where: { $0.id == cursor }) {
                var gap = [Message]()
                while true {
                    let missed = try await api.missed(room.id, after: cursor)
                    gap.append(contentsOf: missed.messages)
                    guard missed.hasMore == true, let next = missed.message.last?.id, next != cursor else { break }
                    cursor = next
                }
                merge(gap, since: start)
            }
            merge(latest.messages, since: start)
            try Task.checkCancellation()
            guard !stopped, inbox?.channel === channel else { return }
            connected = true
        } catch { report(error) }
    }

    func older() async {
        guard !loadingOlder, let before else { return }
        loadingOlder = true
        defer { loadingOlder = false }
        do {
            let start = timeline.revision
            let page = try await api.page(room.id, before: before)
            self.before = page.message.count == 50 && page.before != before ? page.before : nil
            merge(page.messages, since: start)
            error = nil
        } catch { report(error) }
    }

    private func report(_ problem: Error) {
        guard !Task.isCancelled, !stopped else { return }
        if case ChatError.expired = problem { inbox?.expired = true }
        else { error = errorText(problem) }
    }

    private func refreshMessages() {
        messages = timeline.ordered
        saveHistory()
        if let reply = input.reply, let current = timeline[reply.id] {
            input.reply = current.actionable ? current : nil
        }
    }

    func saveHistory() {
        guard loaded, !stopped, let offline = inbox?.offline, let store = offline.store else { return }
        let history = LocalHistory(room: presentRoom, messages: messages, limit: offline.limit)
        store.record(history, keepingBefore: before != nil ? messages.first?.id : nil, limit: offline.limit)
    }

    func restoreReference() async {
        guard let id = input.referenceToRestore else { return }
        do {
            try await locate(id)
            if input.referenceToRestore == id { input.reply = timeline[id] }
        } catch {
            if !Task.isCancelled {
                input.referenceToRestore = nil
                input.persist()
                input.error = showError(error)
            }
        }
    }

    private func merge(_ batch: [Message], since start: Int? = nil) {
        timeline.merge(batch, since: start)
        refreshMessages()
        for id in [input.pending?.id, input.pendingPhoto?.id].compactMap({ $0 }) {
            if let saved = batch.first(where: { $0.id == id && $0.sender == api.member.email }) {
                input.confirm(saved)
                if !input.sending { sending?.cancel() }
            }
        }
    }

    func receive(_ event: Event) {
        switch event {
        case .pollUpdated: pollRevision += 1
        case .posted(let message):
            merge([message])
            if let current = timeline[message.id] { inbox?.updatePreview(room.id, current) }
        case .changed(let change):
            apply(change)
        case .limited(let note, let seconds):
            blockedUntil = Date().addingTimeInterval(Double(seconds))
            sending?.cancel()
            input.sending = false
            input.error = note
        }
    }

    func send() { send(photos: false) }
    func sendPhotos() { send(photos: true) }

    private func send(photos: Bool) {
        guard connected, !input.sending, let channel = inbox?.channel, !stopped else { return }
        guard photos ? !input.attachments.isEmpty && !input.importing : input.canSend else { return }
        guard Date() >= blockedUntil else {
            input.error = "\(max(1, Int(ceil(blockedUntil.timeIntervalSinceNow))))초 후 다시 시도해 주세요."
            return
        }
        input.sending = true
        input.sendingPhoto = photos
        input.error = nil
        let text = input.text.trimmed
        let replyID = input.reply?.id
        sending = Task {
            do {
                let outgoing: Outgoing
                if photos {
                    if let retry = input.pendingPhoto {
                        outgoing = retry
                    } else {
                        outgoing = try await api.upload(input.attachments, room: room.id)
                        try Task.checkCancellation()
                        input.pendingPhoto = outgoing
                    }
                } else if let retry = input.pending, retry.message == text, retry.replyToId == replyID {
                    outgoing = retry
                } else {
                    try await api.check(text)
                    try Task.checkCancellation()
                    outgoing = Outgoing(id: UUID().uuidString.lowercased(), roomId: room.id, message: text,
                                        replyToId: replyID)
                    input.pending = outgoing
                }
                try await inbox?.calls.window.reserve()
                try Task.checkCancellation()
                guard inbox?.channel === channel else { throw ChatError.disconnected }
                try await channel.socket.write(Frame.send(outgoing))
                // The room echo cancels this task. Only query storage when no echo arrives.
                try await Task.sleep(for: .seconds(8))
                let saved = try await api.receipt(outgoing)
                merge([saved])
                if let current = timeline[saved.id] { inbox?.updatePreview(room.id, current) }
            } catch {
                guard !Task.isCancelled else { return }
                input.sending = false
                if case ChatError.expired = error { inbox?.expired = true }
                else if case ChatError.rejected(404, _, _) = error {
                    input.error = "저장을 확인하지 못했습니다. 전송 버튼으로 다시 시도해 주세요."
                } else { input.error = errorText(error) }
            }
        }
    }

    func read(_ id: String?) async {
        guard id == nil ? reportedActive : !stopped else { return }
        reportedActive = id != nil
        do {
            try await api.presence(room.id, through: id)
            if let id, id == messages.last?.id,
               let i = inbox?.rooms.firstIndex(where: { $0.id == room.id }) {
                inbox?.rooms[i].unreadCount = 0
            }
        } catch ChatError.expired { inbox?.expired = true }
        catch { /* A later focus or scroll update will retry. */ }
    }
}

extension Conversation {
    func message(_ id: String) -> Message? { timeline[id] }
    func resetAfterGap() async {
        timeline = Timeline()
        loaded = false
        messages = []
        reactions = [:]
        await preview()
    }

    func hideRemote(_ id: String) {
        if let old = timeline[id] { inbox?.hidePreview(old, in: room.id) }
        timeline.hide(id)
        reactions[id] = nil
        if input.reply?.id == id { input.reply = nil }
        refreshMessages()
    }

    func hidden(_ id: String) -> Bool { timeline.hidden.contains(id) }

    private func apply(_ event: Change, since start: Int? = nil) {
        timeline.apply(event, since: start)
        refreshMessages()
        if timeline[event.id]?.deleted == true { reactions[event.id] = nil }
        if let latest = messages.last, latest.id == event.id { inbox?.updatePreview(room.id, latest) }
    }

    func edit(_ original: Message, text: String) async throws {
        guard let current = timeline[original.id], current.permitsEdit(by: api.member, now: serverNow) else {
            throw ChatError.rejected(409, "전송 후 24시간 이내의 일반 텍스트만 수정할 수 있습니다.")
        }
        guard current.message == original.message else {
            throw ChatError.rejected(409, "다른 기기에서 수정했습니다. 최신 메시지를 다시 열어 주세요.")
        }
        guard (1...255).contains(text.trimmed.utf16.count) else {
            throw ChatError.rejected(400, "메시지를 1~255자로 입력해 주세요.")
        }
        let start = timeline.revision
        let event = try await api.edit(current.id, text: text.trimmed)
        apply(event, since: start)
    }

    func delete(_ original: Message, scope: DeleteScope) async throws {
        guard let current = timeline[original.id], current.actionable else {
            throw ChatError.rejected(409, "삭제할 수 없는 메시지입니다.")
        }
        if scope == .everyone && !current.permitsRemoval(by: api.member, now: serverNow) {
            throw ChatError.rejected(409, "보낸 지 30분 이내인 내 메시지만 모두에게서 삭제할 수 있습니다.")
        }
        if let event = try await api.delete(current.id, scope: scope) {
            apply(event)
        } else {
            inbox?.hidePreview(current, in: room.id)
            timeline.hide(current.id)
            reactions[current.id] = nil
            if input.reply?.id == current.id { input.reply = nil }
            refreshMessages()
        }
    }

    func locate(_ id: String) async throws {
        guard !hidden(id), timeline[id]?.deleted != true else { throw ChatError.rejected(404, "원본을 볼 수 없습니다.") }
        if timeline[id] == nil {
            let start = timeline.revision
            let original = try await api.reference(id, room: room.id)
            try Task.checkCancellation()
            merge([original], since: start)
        }
        guard timeline[id]?.actionable == true else { throw ChatError.rejected(404, "원본을 볼 수 없습니다.") }
    }

    func showError(_ error: Error) -> String {
        if case ChatError.expired = error { inbox?.expired = true }
        return errorText(error)
    }
}
