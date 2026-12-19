import SwiftUI

enum BrowseMode: Identifiable, Equatable {
    case saved, global, search(String), info(String)
    var id: String { title }
    var title: String {
        switch self {
        case .saved: "저장한 메시지"
        case .global: "전체 대화 검색"
        case .search: "대화 검색"
        case .info: "채팅방 정보"
        }
    }
    var room: String? {
        switch self {
        case .saved, .global: nil
        case .search(let id), .info(let id): id
        }
    }
}

struct MessageBrowser: View {
    let inbox: Inbox
    let mode: BrowseMode
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var dates = false
    @State private var from = Date()
    @State private var to = Date()
    @State private var results = [MessageLink]()
    @State private var page = 0
    @State private var searched = false
    @State private var hasNext = false
    @State private var busy = false
    @State private var problem: String?
    @State private var info: RoomInfo?
    @State private var profile: Member?
    @State private var removing: MessageLink?
    @State private var editing: MessageLink?
    @State private var folder = ""
    @FocusState private var focused: Bool

    private var searchValid: Bool {
        if mode == .saved { return query.trimmed.utf16.count <= 120 }
        if mode == .global { return (1...120).contains(query.trimmed.utf16.count) }
        return (1...80).contains(query.trimmed.utf16.count) && (!dates || from.dayKey <= to.dayKey)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 13) {
            HStack {
                Text(mode.title).font(.title2.bold())
                Spacer()
                if busy { ProgressView().controlSize(.small) }
                Button("닫기", systemImage: "xmark.circle.fill") { dismiss() }
                    .labelStyle(.iconOnly).buttonStyle(.plain).font(.title3).foregroundStyle(.secondary)
                    .keyboardShortcut(.cancelAction)
            }
            if case .info(let id) = mode {
                if let room = inbox.rooms.first(where: { $0.id == id }) {
                    RoomControls(inbox: inbox, room: room)
                }
                if let announcement = info?.announcement?.nonempty {
                    Label(announcement, systemImage: "megaphone").lineLimit(3)
                }
            } else {
                inputs
            }
            if let problem {
                HStack {
                    Text(problem).foregroundStyle(.red)
                    Spacer()
                    Button("새로고침") { Task { await load() } }.disabled(busy)
                }
            }
            Divider()
            ScrollView {
                VStack(alignment: .leading, spacing: 9) {
                    if let info {
                        Text("참여자 \(info.members.count)명").font(.headline)
                        let people = [inbox.api.member] + (inbox.rooms.first { $0.id == mode.room }?.participants ?? [])
                        ForEach(info.members) { person in
                            let member = people.first { $0.number == person.id }
                            Button { profile = member } label: {
                                HStack(spacing: 9) {
                                    Avatar(title: person.name, size: 29, path: member?.profile)
                                    Text(person.name).lineLimit(1)
                                    if member?.email == inbox.api.member.email { Text("나").foregroundStyle(.secondary) }
                                    if person.id == info.hostId || person.id == info.deputyId {
                                        Text(person.id == info.hostId ? "방장" : "부방장")
                                            .font(.caption.bold()).foregroundStyle(Color.brand)
                                    }
                                    Spacer()
                                    if member != nil { Image(systemName: "chevron.right").foregroundStyle(.secondary) }
                                }.contentShape(Rectangle())
                            }.buttonStyle(.plain).disabled(member == nil)
                        }
                        Divider().padding(.vertical, 5)
                        Label("고정 메시지", systemImage: "pin").font(.headline)
                    }
                    if !busy && results.isEmpty && problem == nil {
                        Text(emptyText).foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity).padding(.vertical, 55)
                    }
                    ForEach(results) { item in row(item) }
                    if hasNext {
                        Button("더 보기") { Task { await load(next: true) } }
                            .disabled(busy).frame(maxWidth: .infinity)
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(22).frame(width: 470, height: 436)
        .sheet(item: $profile) { member in
            ProfileView(inbox: inbox, member: member) { dismiss() }
        }
        .task {
            focused = true
            if mode == .global { return }
            if case .search = mode { return }
            await load()
        }
        .alert(mode == .saved ? "개인 저장을 해제할까요?" : "채팅방 고정을 해제할까요?",
               isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
               presenting: removing) { item in
            Button("취소", role: .cancel) {}
            Button("해제", role: .destructive) { change(item, folder: nil) }
        } message: { _ in
            Text(mode == .saved ? "원본 메시지는 그대로 유지됩니다." : "모든 참여자의 고정 목록에서 사라집니다.")
        }
    }

    private var emptyText: String {
        if case .info = mode { return "고정한 메시지가 없습니다." }
        if !searched { return "대화에서 찾을 단어를 입력하세요." }
        return mode == .saved && query.isEmpty ? "저장한 메시지가 없습니다." : "검색 결과가 없습니다."
    }

    private var inputs: some View {
        VStack(alignment: .leading, spacing: 9) {
            HStack {
                TextField(mode == .saved ? "폴더 이름 또는 메시지 검색" : "대화 내용 검색", text: $query)
                    .focused($focused)
                    .onSubmit { if searchValid { Task { await load() } } }
                Button("검색") { Task { await load() } }
                    .buttonStyle(.borderedProminent).disabled(!searchValid)
            }.controlSize(.large)
            if mode == .global {
                Text("참여 중인 모든 방에서 최신 결과 8건을 표시합니다.").font(.caption).foregroundStyle(.secondary)
            }
            if case .search = mode {
                HStack(spacing: 7) {
                    Toggle("기간", isOn: $dates)
                    if dates {
                        DatePicker("시작일", selection: $from, displayedComponents: .date).labelsHidden()
                        Text("–")
                        DatePicker("종료일", selection: $to, displayedComponents: .date).labelsHidden()
                    }
                }
            }
            if !searchValid && !query.trimmed.isEmpty {
                Text(dates && from.dayKey > to.dayKey ? "검색 기간을 확인해 주세요." :
                     "검색어를 \(mode.room == nil ? 120 : 80)자 이내로 입력하세요.").foregroundStyle(.red)
            }
        }
        .disabled(busy)
        .onChange(of: query) { reset() }
        .onChange(of: dates) { reset() }
        .onChange(of: from) { reset() }
        .onChange(of: to) { reset() }
    }

    private func row(_ item: MessageLink) -> some View {
        let room = item.room ?? mode.room ?? ""
        let active = inbox.active.flatMap { $0.room.id == room ? $0 : nil }
        let source = active?.message(item.id)
        let unavailable = active?.hidden(item.id) == true || source?.deleted == true
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Button {
                    do {
                        try inbox.openMessage(room: room, message: item.id)
                        dismiss()
                    } catch { problem = errorText(error) }
                } label: {
                    VStack(alignment: .leading, spacing: 5) {
                        if mode == .global {
                            Label(inbox.rooms.first { $0.id == room }?.title ?? "채팅방", systemImage: "bubble.left")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        if let folder = item.folder {
                            let title = inbox.rooms.first(where: { $0.id == room })?.title ?? "채팅방"
                            Label("\(folder) · \(title)", systemImage: "folder").font(.caption).foregroundStyle(.secondary)
                        }
                        if let sentAt = item.sentAt {
                            Text("\(sentAt.prefix(10))  \(sentAt.chatTime)").font(.caption).foregroundStyle(.secondary)
                        }
                        Text(highlighted(unavailable ? "원본을 볼 수 없습니다." : source?.text ?? item.text, term: query.trimmed))
                            .lineLimit(3).multilineTextAlignment(.leading)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                }.buttonStyle(.plain).help("대화에서 보기").disabled(unavailable)
                if mode == .saved {
                    Button("폴더 변경", systemImage: "folder") {
                        folder = item.folder ?? ""
                        editing = item
                    }.labelStyle(.iconOnly).help("폴더 변경")
                    Button("저장 해제") { removing = item }
                } else if case .info = mode {
                    Button("고정 해제") { removing = item }
                }
            }
            if editing?.id == item.id {
                HStack {
                    TextField("폴더 이름 (최대 40자)", text: $folder)
                    Button("취소") { editing = nil }
                    Button("변경") { change(item, folder: folder) }.disabled(folder.trimmed.utf16.count > 40)
                }
            }
            Divider()
        }
        .disabled(busy)
    }

    private func reset() {
        results = []
        hasNext = false
        searched = false
        editing = nil
        problem = nil
    }

    private func load(next: Bool = false) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        if !next { reset() }
        problem = nil
        let index = next ? page + 1 : 0
        do {
            let list: [MessageLink]
            switch mode {
            case .global:
                list = try await inbox.api.findMessages(query)
                hasNext = false
            case .saved:
                list = try await inbox.api.saved(query, page: index)
                hasNext = list.count == 30
            case .info(let room):
                let result = try await inbox.api.info(room)
                info = result
                list = result.pins
            case .search(let room):
                let result = try await inbox.api.search(room: room, text: query, page: index,
                                                        from: dates ? from.dayKey : nil, to: dates ? to.dayKey : nil)
                list = result.0
                hasNext = result.1
            }
            page = index
            searched = true
            var ids = Set(results.map(\.id))
            results += list.filter { ids.insert($0.id).inserted }
        } catch { handle(error) }
    }

    private func change(_ item: MessageLink, folder: String?) {
        guard !busy else { return }
        busy = true
        Task {
            do {
                if mode == .saved { try await inbox.api.bookmark(item.id, folder: folder) }
                else { try await inbox.api.pin(item.id, pinned: false) }
                busy = false
                await load()
            } catch {
                busy = false
                handle(error)
            }
        }
    }

    private func handle(_ error: Error) {
        if case ChatError.expired = error { inbox.expired = true }
        else { problem = errorText(error) }
    }
}
