import CryptoKit
import Foundation
import Observation

struct LocalDraft: Codable, Sendable {
    let text: String
    let replyID: String?
    let pending, photo: Outgoing?
    let pictures: [String]
}

struct LocalHistory: Codable, Identifiable, Sendable {
    struct Line: Codable, Identifiable, Sendable {
        let id, name, sent: String
        var text: String
    }
    let id, title: String
    var lines: [Line]
    var updated: Date

    init(room: Room, messages: [Message], limit: Int = 50) {
        id = room.id
        title = room.title
        updated = Date()
        lines = messages.suffix(limit).filter { $0.actionable && !$0.moderated }.map {
            Line(id: $0.id, name: $0.author, sent: $0.registerTime, text: $0.text)
        }
    }
}

// A per-account key is stored separately from the files. Bind each encrypted
// record to its file name so files cannot be substituted across rooms.
final class OfflineStore: Sendable {
    let directory: URL
    private let key: SymmetricKey
    private let queue = DispatchQueue(label: "com.kwanwoo.app.macchat.storage", qos: .utility)
    private let failure: @Sendable () -> Void

    static func hash(_ input: String) -> String {
        SHA256.hash(data: Data(input.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    init(directory: URL, key: SymmetricKey, failure: @escaping @Sendable () -> Void = {}) throws {
        self.directory = directory
        self.key = key
        self.failure = failure
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true,
                                                attributes: [.posixPermissions: 0o700])
    }

    static func folder(for account: String) throws -> URL {
        guard account.range(of: "^[a-f0-9]{64}$", options: .regularExpression) != nil else { throw ChatError.invalidResponse }
        let root = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                               appropriateFor: nil, create: true)
        return root.appending(path: "KwanwooChat/" + account, directoryHint: .isDirectory)
    }

    static func open(account: String, create: Bool, failure: @escaping @Sendable () -> Void = {}) async throws -> OfflineStore {
        var folder = try Self.folder(for: account)
        let vault = KeychainSession(service: "com.kwanwoo.app.macchat.cache." + account)
        let key: SymmetricKey
        if let text = try vault.read(), let raw = Data(base64Encoded: text), raw.count == 32 {
            key = SymmetricKey(data: raw)
        } else if create {
            key = SymmetricKey(size: .bits256)
            try vault.write(key.withUnsafeBytes { Data($0).base64EncodedString() })
        } else { throw ChatError.rejected(404, "보관함 키를 찾을 수 없습니다.") }
        let store = try OfflineStore(directory: folder, key: key, failure: failure)
        var flags = URLResourceValues()
        flags.isExcludedFromBackup = true
        try folder.setResourceValues(flags)
        return store
    }

    private func save(_ data: Data, _ name: String) throws {
        let box = try AES.GCM.seal(data, using: key, authenticating: Data(name.utf8))
        guard let encrypted = box.combined else { throw ChatError.invalidResponse }
        try encrypted.write(to: directory.appendingPathComponent(name), options: .atomic)
    }

    private func read(_ name: String) throws -> Data {
        let data = try Data(contentsOf: directory.appendingPathComponent(name))
        return try AES.GCM.open(AES.GCM.SealedBox(combined: data), using: key, authenticating: Data(name.utf8))
    }

    private func enqueue(_ job: @escaping @Sendable () throws -> Void) {
        queue.async { [self] in
            do { try job() }
            catch { failure() }
        }
    }

    private func delete(_ name: String) throws {
        let url = directory.appendingPathComponent(name)
        if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
    }

    func saveDraft(_ draft: LocalDraft, room: String, files: [Attachment]?) {
        let prefix = Self.hash(room)
        enqueue { [self] in
            if let files {
                for photo in files {
                    let file = prefix + "." + photo.id.uuidString
                    if !FileManager.default.fileExists(atPath: directory.appendingPathComponent(file).path) {
                        try save(photo.data, file)
                    }
                }
            }
            if draft.text.isEmpty && draft.replyID == nil && draft.pictures.isEmpty && draft.pending == nil {
                try delete(prefix + ".draft")
            } else {
                try save(JSONEncoder().encode(draft), prefix + ".draft")
            }
            if files != nil {
                for name in try FileManager.default.contentsOfDirectory(atPath: directory.path)
                where name.hasPrefix(prefix + ".") && UUID(uuidString: String(name.suffix(36))) != nil &&
                      !draft.pictures.contains(String(name.suffix(36))) {
                    try delete(name)
                }
            }
        }
    }

    func draft(_ room: String) -> LocalDraft? {
        queue.sync {
            guard let data = try? read(Self.hash(room) + ".draft") else { return nil }
            return try? JSONDecoder().decode(LocalDraft.self, from: data)
        }
    }

    func photos(_ ids: [String], room: String) async throws -> [Attachment] {
        try ids.map { id in
            guard let uuid = UUID(uuidString: id) else { throw ChatError.invalidResponse }
            return try Attachment(data: read(Self.hash(room) + "." + uuid.uuidString), id: uuid)
        }
    }

    func record(_ history: LocalHistory, keepingBefore first: String? = nil, limit: Int = 50) {
        enqueue { [self] in
            let name = Self.hash(history.id) + ".history"
            var merged = history
            // Only preserve the older part of the local archive. The current
            // page is authoritative, including deletions and moderation.
            if let first, limit > 50, let bytes = try? read(name),
               let previous = try? JSONDecoder().decode(LocalHistory.self, from: bytes),
               let boundary = previous.lines.firstIndex(where: { $0.id == first }) {
                let fresh = Set(history.lines.map(\.id))
                let older = previous.lines.prefix(boundary).filter { !fresh.contains($0.id) }
                merged.lines = Array((older + history.lines).suffix(limit))
            }
            try save(JSONEncoder().encode(merged), name)
        }
    }

    func trimHistory(to limit: Int) {
        enqueue { [self] in
            for name in try FileManager.default.contentsOfDirectory(atPath: directory.path) where name.hasSuffix(".history") {
                var history = try JSONDecoder().decode(LocalHistory.self, from: read(name))
                guard history.lines.count > limit else { continue }
                history.lines = Array(history.lines.suffix(limit))
                try save(JSONEncoder().encode(history), name)
            }
        }
    }

    func change(_ event: Change, room: String) {
        let name = Self.hash(room) + ".history"
        enqueue { [self] in
            guard let bytes = try? read(name) else { return }
            var history = try JSONDecoder().decode(LocalHistory.self, from: bytes)
            guard let index = history.lines.firstIndex(where: { $0.id == event.id }) else { return }
            if event.action == "UPDATED", let text = event.message { history.lines[index].text = text }
            else { history.lines.remove(at: index) }
            try save(JSONEncoder().encode(history), name)
        }
    }

    func histories() async throws -> [LocalHistory] {
        try queue.sync {
            let files = try FileManager.default.contentsOfDirectory(atPath: directory.path)
            return try files.filter { $0.hasSuffix(".history") }.map {
                try JSONDecoder().decode(LocalHistory.self, from: read($0))
            }.sorted { $0.updated > $1.updated }
        }
    }

    func saveOutbox(_ rows: [Outgoing], room: String) throws {
        let name = Self.hash(room) + ".outbox"
        try queue.sync {
            if rows.isEmpty { try delete(name) }
            else { try save(JSONEncoder().encode(rows), name) }
        }
    }

    func outbox(_ room: String) -> [Outgoing] {
        queue.sync {
            (try? JSONDecoder().decode([Outgoing].self, from: read(Self.hash(room) + ".outbox"))) ?? []
        }
    }

    func saveCalls(_ calls: [CallRecord]) {
        enqueue { [self] in
            if calls.isEmpty { try delete("calls") }
            else { try save(JSONEncoder().encode(calls), "calls") }
        }
    }

    func callRecords() -> [CallRecord] {
        queue.sync { (try? JSONDecoder().decode([CallRecord].self, from: read("calls"))) ?? [] }
    }

    func clearHistories() {
        enqueue { [self] in
            for name in try FileManager.default.contentsOfDirectory(atPath: directory.path)
            where name.hasSuffix(".history") { try delete(name) }
        }
    }

    func prune(keeping rooms: [String]) {
        let allowed = Set(rooms.map(Self.hash))
        enqueue { [self] in
            for name in try FileManager.default.contentsOfDirectory(atPath: directory.path)
            where name != "calls" && !allowed.contains(String(name.prefix(64))) { try delete(name) }
        }
    }

    func flush() { queue.sync {} }

    func erase() throws {
        try queue.sync { try FileManager.default.removeItem(at: directory) }
    }
}

@MainActor @Observable
final class Offline {
    let account: String
    var store: OfflineStore?
    var problem: String?
    var busy = false
    private var discardWhenOpened = false
    private var preference: String { "offline." + account }

    private(set) var limit: Int
    init(_ member: Member) {
        account = OfflineStore.hash(member.email)
        let stored = UserDefaults.standard.integer(forKey: "offline.limit." + OfflineStore.hash(member.email))
        limit = [50, 200, 500].contains(stored) ? stored : 50
    }

    func setLimit(_ value: Int) {
        guard [50, 200, 500].contains(value) else { return }
        if value < limit { store?.trimHistory(to: value) }
        limit = value
        UserDefaults.standard.set(value, forKey: "offline.limit." + account)
    }

    func open(create: Bool) async {
        guard !busy, create || UserDefaults.standard.bool(forKey: preference) else { return }
        busy = true
        discardWhenOpened = false
        defer {
            busy = false
            if discardWhenOpened { disable() }
        }
        do {
            store = try await OfflineStore.open(account: account, create: create) { [weak self] in
                Task { @MainActor in self?.problem = "저장 공간을 확인해 주세요. 최근 내용을 보관하지 못했습니다." }
            }
            UserDefaults.standard.set(true, forKey: preference)
            UserDefaults.standard.set(account, forKey: "offline.last")
            problem = nil
        } catch { problem = errorText(error) }
    }

    func disable() {
        if busy { discardWhenOpened = true; return }
        let defaults = UserDefaults.standard
        if defaults.string(forKey: "offline.last") == account { defaults.removeObject(forKey: "offline.last") }
        guard store != nil || defaults.bool(forKey: preference) else { return }
        do {
            if let current = store { try current.erase() }
            else {
                let url = try OfflineStore.folder(for: account)
                if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
            }
            store = nil
            try KeychainSession(service: "com.kwanwoo.app.macchat.cache." + account).clear()
            defaults.removeObject(forKey: preference)
            defaults.removeObject(forKey: "offline.limit." + account)
            limit = 50
            problem = nil
        } catch { problem = "이 Mac의 보관함을 완전히 지우지 못했습니다. " + errorText(error) }
    }
}
