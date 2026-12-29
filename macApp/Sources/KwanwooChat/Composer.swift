import Foundation
import Observation

// Capture the message and reply together before validation can suspend.
struct TextDraft {
    static let limit = 255
    let text: String
    let replyID: String?

    init(_ text: String, replyID: String? = nil) {
        self.text = text.trimmed
        self.replyID = replyID
    }

    var isValid: Bool { (1...Self.limit).contains(text.utf16.count) }

    func retry(_ pending: Outgoing?) -> Outgoing? {
        guard let pending, pending.message == text, pending.replyToId == replyID else { return nil }
        return pending
    }

    func outgoing(in room: String, retrying pending: Outgoing? = nil) -> Outgoing {
        let id = retry(pending)?.id ?? UUID().uuidString.lowercased()
        return Outgoing(id: id, roomId: room, message: text, replyToId: replyID)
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
    var draft: TextDraft { TextDraft(text, replyID: reply?.id) }
    var canSend: Bool { !sending && referenceToRestore == nil && draft.isValid }
    var pendingMessages: [Outgoing] { [pending, pendingPhoto].compactMap { $0 } }

    func prepare(_ draft: TextDraft, room: String, api: ChatAPI) async throws -> Outgoing {
        if let retry = draft.retry(pending) { return retry }
        try await api.check(draft.text)
        try Task.checkCancellation()
        let message = draft.outgoing(in: room)
        pending = message
        return message
    }

    func preparePhotos(room: String, api: ChatAPI) async throws -> Outgoing {
        if let pendingPhoto { return pendingPhoto }
        let uploaded = try await api.upload(attachments, room: room)
        try Task.checkCancellation()
        pendingPhoto = uploaded
        return uploaded
    }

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
