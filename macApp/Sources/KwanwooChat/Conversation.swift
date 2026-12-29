import Foundation
import Observation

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
            before = latest.olderCursor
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
            if var cursor = boundary, latest.isFull, !latest.message.contains(where: { $0.id == cursor }) {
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
            self.before = page.olderCursor != before ? page.olderCursor : nil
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
        for pending in input.pendingMessages {
            if let saved = batch.first(where: { $0.id == pending.id && $0.sender == api.member.email }) {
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
        let draft = input.draft
        sending = Task {
            do {
                let outgoing: Outgoing
                if photos {
                    outgoing = try await input.preparePhotos(room: room.id, api: api)
                } else {
                    outgoing = try await input.prepare(draft, room: room.id, api: api)
                }
                try await inbox?.calls.window.reserve()
                try Task.checkCancellation()
                guard inbox?.channel === channel else { throw ChatError.disconnected }
                try await channel.socket.write(Frame.send(outgoing))
                // The room echo cancels this task. Only query storage when no echo arrives.
                try await Task.sleep(for: .seconds(8))
                let saved = try await api.receipt(outgoing)
                receive(.posted(saved))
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
        hide(id, preview: timeline[id])
    }

    private func hide(_ id: String, preview: Message?) {
        if let preview { inbox?.hidePreview(preview, in: room.id) }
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
        let draft = TextDraft(text)
        guard draft.isValid else {
            throw ChatError.rejected(400, "메시지를 1~\(TextDraft.limit)자로 입력해 주세요.")
        }
        let start = timeline.revision
        let event = try await api.edit(current.id, text: draft.text)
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
            hide(current.id, preview: current)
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
