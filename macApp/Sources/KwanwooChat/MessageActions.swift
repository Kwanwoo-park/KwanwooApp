import SwiftUI

enum MessageAction: String {
    case edit = "메시지 수정"
    case hide = "나만 삭제"
    case delete = "모두에게 삭제"
    case react = "이모지 반응"
    case save = "내 폴더에 저장"
    case pin = "채팅방 고정"
    case todo = "할 일로 저장"
    case report = "메시지 신고"
}

struct MessageSelection: Identifiable {
    let id = UUID()
    let message: Message
    let action: MessageAction
}

struct MessageMenu: View {
    let conversation: Conversation
    let message: Message
    let present: (MessageAction) -> Void
    private var user: Member { conversation.api.member }

    @ViewBuilder var body: some View {
        Button("인용 답장", systemImage: "arrowshape.turn.up.left") {
            conversation.input.reply = message
        }.disabled(conversation.input.sending)
        Button("텍스트 복사", systemImage: "doc.on.doc") {
            guard let current = conversation.message(message.id), current.actionable else { return }
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(current.text, forType: .string)
        }
        if !message.moderated {
            Button("이모지 반응", systemImage: "face.smiling") { present(.react) }
            Divider()
            Button("내 폴더에 저장…", systemImage: "bookmark") { present(.save) }
            Button("채팅방 고정 관리…", systemImage: "pin") { present(.pin) }
        }
        Button("할 일로 저장…", systemImage: "checkmark.circle") { present(.todo) }
        Divider()
        if message.permitsEdit(by: user, now: conversation.serverNow) {
            Button("수정…", systemImage: "pencil") { present(.edit) }
        }
        if message.sender != user.email {
            Button("신고…", systemImage: "flag") { present(.report) }
        }
        Button("나만 삭제…", systemImage: "eye.slash", role: .destructive) { present(.hide) }
        if message.permitsRemoval(by: user, now: conversation.serverNow) {
            Button("모두에게 삭제…", systemImage: "trash", role: .destructive) { present(.delete) }
        }
    }
}

struct MessageDialog: View {
    let selection: MessageSelection
    let conversation: Conversation
    @Environment(\.dismiss) private var dismiss
    @State private var value: String
    @State private var due = Date()
    @State private var includeDue = false
    @State private var reason: ReportReason?
    @State private var detail = ""
    @State private var pinned: Bool?
    @State private var reactions: Reactions?
    @State private var problem: String?
    @State private var busy = false
    @FocusState private var focused: Bool

    init(selection: MessageSelection, conversation: Conversation) {
        self.selection = selection
        self.conversation = conversation
        let prefill = selection.action == .edit || selection.action == .todo
        _value = State(initialValue: prefill ? selection.message.text : "")
    }

    private var api: ChatAPI { conversation.api }
    private var action: MessageAction { selection.action }
    private var id: String { selection.message.id }
    private var current: Message? { conversation.message(id) }
    private var destructive: Bool { action == .hide || action == .delete }
    private var needsLoad: Bool { action == .react && reactions == nil || action == .pin && pinned == nil }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(action.rawValue).font(.title2.bold())
            if let message = current, message.actionable {
                if action != .edit {
                    VStack(alignment: .leading, spacing: 5) {
                        Text(message.author).font(.callout.bold())
                        Text(verbatim: message.text).lineLimit(3).foregroundStyle(.secondary)
                    }
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading)
                    .background(.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 10))
                }
                fields
            } else {
                Text("더 이상 사용할 수 없는 메시지입니다.").foregroundStyle(.secondary)
            }
            if let problem { Text(problem).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true) }
            HStack {
                if busy || (needsLoad && problem == nil) { ProgressView().controlSize(.small) }
                Spacer()
                Button(action == .react ? "닫기" : "취소") { dismiss() }.keyboardShortcut(.cancelAction)
                if needsLoad && problem != nil {
                    Button("다시 시도") { Task { await load() } }
                } else if action != .react {
                    Button(confirmTitle, role: destructive ? .destructive : nil) { submit() }
                        .buttonStyle(.borderedProminent).tint(destructive ? Color.red : .brand)
                        .disabled(!valid)
                }
            }
        }
        .frame(width: 388).padding(24).disabled(busy).interactiveDismissDisabled(busy)
        .onAppear { focused = true }
        .task { if needsLoad { await load() } }
    }

    @ViewBuilder private var fields: some View {
        switch action {
        case .edit:
            textInput("수정할 내용", limit: 255)
            if current?.message != selection.message.message {
                Text("다른 기기에서 내용이 바뀌었습니다. 최신 메시지를 다시 열어 주세요.").foregroundStyle(.orange)
            }
        case .hide:
            Text("내 대화에서만 사라집니다. 다른 참여자는 계속 볼 수 있습니다.")
        case .delete:
            Text("모든 참여자의 대화에서 삭제합니다. 삭제한 내용은 복구할 수 없습니다.")
        case .save:
            textInput("폴더 이름", limit: 40)
            Text("비워 두면 미분류에 저장합니다. 기존에 저장한 메시지는 이 폴더로 옮깁니다.").font(.callout).foregroundStyle(.secondary)
        case .pin:
            if let pinned {
                Text(pinned ? "이 방의 고정 목록에서 해제할까요?" : "이 채팅방의 모든 참여자가 고정 목록에서 볼 수 있습니다.")
            }
        case .react:
            if let reactions {
                HStack(spacing: 8) {
                    ForEach(Reactions.choices, id: \.self) { emoji in
                        Button {
                            submit(emoji: emoji == reactions.mine ? "" : emoji)
                        } label: {
                            VStack(spacing: 6) {
                                Text(emoji).font(.system(size: 24))
                                Text("\(reactions.counts[emoji, default: 0])").monospacedDigit()
                            }
                            .frame(maxWidth: .infinity).padding(.vertical, 10)
                            .background(emoji == reactions.mine ? Color.brand.opacity(0.2) : Color.primary.opacity(0.045),
                                        in: RoundedRectangle(cornerRadius: 11))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("\(emoji) \(reactions.counts[emoji, default: 0])개")
                    }
                }
                Text("내 반응을 다시 누르면 취소됩니다.").foregroundStyle(.secondary)
            }
        case .todo:
            textInput("할 일", limit: 255)
            HStack {
                Toggle("마감일", isOn: $includeDue)
                if includeDue { DatePicker("마감일", selection: $due, displayedComponents: .date).labelsHidden() }
            }
        case .report:
            Picker("신고 사유", selection: $reason) {
                Text("선택해 주세요").tag(nil as ReportReason?)
                ForEach(ReportReason.allCases, id: \.self) { item in Text(item.title).tag(Optional(item)) }
            }
            if reason == .other { TextField("기타 사유 (최대 200자)", text: $detail) }
            textInput("신고 내용", limit: 1000)
            Text("위 메시지와 신고 내용이 관리자에게 전달됩니다.").font(.callout).foregroundStyle(.secondary)
        }
    }

    private func textInput(_ label: String, limit: Int) -> some View {
        VStack(spacing: 7) {
            HStack {
                Text(label).font(.headline)
                Spacer()
                Text("\(value.trimmed.utf16.count)/\(limit)").font(.caption).monospacedDigit()
                    .foregroundStyle(value.trimmed.utf16.count > limit ? Color.red : .secondary)
            }
            TextField(label, text: $value, axis: .vertical)
                .lineLimit(action == .save ? 1...1 : 3...6).focused($focused)
                .textFieldStyle(.plain).padding(11)
                .background(Color.surface, in: RoundedRectangle(cornerRadius: 9))
                .overlay(RoundedRectangle(cornerRadius: 9).stroke(Color.primary.opacity(0.15)))
        }
    }

    private var valid: Bool {
        guard current?.actionable == true, !needsLoad else { return false }
        let count = value.trimmed.utf16.count
        switch action {
        case .edit: return (1...255).contains(count) && value.trimmed != current?.text && current?.message == selection.message.message
        case .save: return count <= 40
        case .todo: return (1...255).contains(count)
        case .report:
            return reason != nil && (1...1000).contains(count) &&
                (reason != .other || (1...200).contains(detail.trimmed.utf16.count))
        default: return true
        }
    }

    private var confirmTitle: String {
        switch action {
        case .pin: pinned == true ? "고정 해제" : "고정"
        case .hide, .delete: action.rawValue
        case .report: "신고 제출"
        case .todo: "할 일 추가"
        default: "저장"
        }
    }

    private func load() async {
        problem = nil
        do {
            if action == .react {
                let response = try await api.reactions(id)
                reactions = response
                conversation.setReactions(response, for: id)
            } else if action == .pin {
                pinned = try await api.info(conversation.room.id).pins.contains { $0.id == id }
            }
        } catch { problem = conversation.showError(error) }
    }

    private func submit(emoji: String? = nil) {
        guard !busy, valid, let message = current else { return }
        busy = true
        problem = nil
        Task {
            defer { busy = false }
            do {
                switch action {
                case .edit:
                    try await conversation.edit(selection.message, text: value)
                case .hide, .delete:
                    try await conversation.delete(message, scope: action == .hide ? .personal : .everyone)
                case .save:
                    try await api.bookmark(id, folder: value)
                    conversation.notice = "내 폴더에 저장했습니다."
                case .pin:
                    try await api.pin(id, pinned: pinned != true)
                    conversation.notice = pinned == true ? "고정을 해제했습니다." : "채팅방에 고정했습니다."
                case .react:
                    guard let emoji else { return }
                    conversation.setReactions(try await api.reactions(id, set: emoji), for: id)
                case .todo:
                    try await api.addTask(id, room: conversation.room.id, text: value, due: includeDue ? due.dayKey : nil)
                    conversation.notice = "할 일에 추가했습니다."
                case .report:
                    guard let reason else { return }
                    try await api.report(message, reason: reason, detail: detail, description: value)
                    conversation.notice = "신고를 접수했습니다."
                }
                dismiss()
            } catch { problem = conversation.showError(error) }
        }
    }
}

extension Date {
    var dayKey: String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        let parts = calendar.dateComponents([.year, .month, .day], from: self)
        return String(format: "%04d-%02d-%02d", parts.year!, parts.month!, parts.day!)
    }
}
