import SwiftUI

struct NewChatView: View {
    let inbox: Inbox
    @Environment(\.dismiss) private var dismiss
    @State private var mode: Mode = .direct
    @State private var value = ""
    @State private var results: [MemberSearchHit]?
    @State private var nextBeforeId: Int?
    @State private var profile: Member?
    @State private var busy = false
    @State private var problem: String?
    @FocusState private var focused: Bool

    private enum Mode: String, CaseIterable {
        case direct = "1:1 대화", group = "단체방 만들기", join = "초대로 참여"

        var prompt: String {
            switch self {
            case .direct: "회원 이름 또는 이메일"
            case .group: "단체방 이름 (최대 80자)"
            case .join: "초대 링크 또는 방 코드"
            }
        }
    }

    private var email: Bool { mode == .direct && value.contains("@") }
    private var valid: Bool {
        guard !value.trimmed.isEmpty else { return false }
        switch mode {
        case .direct: return value.trimmed != inbox.api.member.email
        case .group: return value.trimmed.utf16.count <= 80
        case .join: return RoomInvite(value) != nil
        }
    }
    private var button: String {
        switch mode {
        case .direct: email ? "대화 시작" : "회원 검색"
        case .group: "만들기"
        case .join: "참여"
        }
    }
    private var guide: String {
        switch mode {
        case .direct: "이름으로 회원을 찾거나 이메일을 입력해 바로 대화합니다."
        case .group: "방을 만든 뒤 채팅방 정보에서 초대 링크를 복사할 수 있습니다."
        case .join: "Kwanwoo 초대 링크 또는 방 코드를 입력하면 해당 방에 참여합니다."
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 15) {
            Text("새 대화").font(.title2.bold())
            Picker("대화 유형", selection: $mode) {
                ForEach(Mode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
            }.pickerStyle(.segmented).labelsHidden()
            .onChange(of: mode) { value = ""; reset(); focused = true }
            Text(guide).font(.callout).foregroundStyle(.secondary)
            TextField(mode.prompt, text: $value).controlSize(.large).focused($focused)
                .onChange(of: value) { reset() }
                .onSubmit { submit() }
            if let results {
                if results.isEmpty && nextBeforeId == nil {
                    Text("검색 결과가 없습니다.").foregroundStyle(.secondary)
                } else {
                    ScrollView {
                        LazyVStack(spacing: 4) {
                            ForEach(results) { member in
                                HStack(spacing: 10) {
                                    Button { submit(member, showProfile: true) } label: {
                                        HStack {
                                            Avatar(title: member.name, size: 34, path: member.profile)
                                            Text(member.name).font(.headline).lineLimit(1)
                                            Spacer()
                                        }.contentShape(Rectangle())
                                    }.buttonStyle(.plain).help("프로필 보기")
                                    Button("대화") { submit(member) }
                                }.padding(.vertical, 4)
                            }
                        }
                    }.frame(height: min(188, CGFloat(results.count) * 48))
                    if let nextBeforeId {
                        Button("더 보기") { submit(beforeId: nextBeforeId) }
                    }
                }
            }
            if let problem { Text(problem).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true) }
            if mode == .join && !value.trimmed.isEmpty && !valid {
                Text("올바른 초대 링크나 방 코드를 입력해 주세요.").foregroundStyle(.red)
            }
            HStack {
                if busy { ProgressView().controlSize(.small) }
                Spacer()
                Button("취소") { dismiss() }.keyboardShortcut(.cancelAction)
                Button(button) { submit() }.buttonStyle(.borderedProminent).disabled(!valid)
            }
        }
        .padding(24).frame(width: 448).disabled(busy).interactiveDismissDisabled(busy)
        .onAppear { focused = true }
        .sheet(item: $profile) { member in
            ProfileView(inbox: inbox, member: member) { dismiss() }
        }
    }

    private func reset() {
        results = nil
        nextBeforeId = nil
        problem = nil
    }

    private func submit(_ member: MemberSearchHit? = nil, showProfile: Bool = false, beforeId: Int? = nil) {
        guard !busy, valid else { return }
        busy = true
        problem = nil
        Task {
            defer { busy = false }
            do {
                switch mode {
                case .direct:
                    if let member {
                        let target = try await inbox.api.resolveMember(member)
                        if showProfile { profile = target; return }
                        try await inbox.direct(target.email)
                    }
                    else if email { try await inbox.direct(value) }
                    else {
                        let page = try await inbox.api.searchMembers(value, beforeId: beforeId)
                        let previous = beforeId == nil ? [] : (results ?? [])
                        var seen = Set(previous.map(\.id))
                        results = previous + page.list.filter { seen.insert($0.id).inserted }
                        nextBeforeId = page.nextBeforeId
                        return
                    }
                case .group: try await inbox.createGroup(value)
                case .join:
                    guard let invite = RoomInvite(value) else { return }
                    try await inbox.join(invite)
                }
                dismiss()
            } catch {
                if case ChatError.expired = error { inbox.expired = true }
                problem = errorText(error)
            }
        }
    }
}

struct ProfileView: View {
    let inbox: Inbox
    let member: Member
    var opened: () -> Void = {}
    @Environment(\.dismiss) private var dismiss
    @State private var stats: ProfileStats?
    @State private var page: ProfilePage?
    @State private var following: Bool?
    @State private var problem: String?
    @State private var busy = false

    var body: some View {
        let me = member.email == inbox.api.member.email
        VStack(spacing: 15) {
            HStack {
                Text(me ? "내 프로필" : "회원 프로필").font(.headline)
                Spacer()
                Button("닫기", systemImage: "xmark") { dismiss() }.buttonStyle(.plain)
                    .labelStyle(.iconOnly).keyboardShortcut(.cancelAction)
            }
            Avatar(title: member.displayName, size: 96, path: member.profile)
            VStack(spacing: 5) {
                Text(member.displayName).font(.title2.bold()).lineLimit(2)
                if me { Text(member.email).font(.callout).foregroundStyle(.secondary).textSelection(.enabled) }
            }
            if let stats {
                HStack(spacing: 26) {
                    Button("팔로워 \(stats.followers)") { page = .followers }
                    Button("팔로잉 \(stats.following)") { page = .following }
                }.buttonStyle(.link).font(.callout.weight(.medium)).monospacedDigit()
            } else if problem == nil { ProgressView().controlSize(.small) }
            if let problem {
                Text(problem).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            }
            HStack {
                Button("작성 게시글") { page = .posts }
                if let following {
                    Button(following ? "팔로우 취소" : "팔로우") {
                        busy = true
                        Task {
                            defer { busy = false }
                            do {
                                self.following = try await inbox.api.follow(member, enabled: !following)
                                stats = try await inbox.api.profile(member)
                                problem = nil
                            } catch { handle(error) }
                        }
                    }
                }
                if !me { Button("회원 신고") { page = .report } }
            }
            if !me {
                Button("1:1 대화", systemImage: "bubble.left") {
                    busy = true
                    Task {
                        defer { busy = false }
                        do {
                            try await inbox.direct(member.email)
                            dismiss()
                            opened()
                        } catch { handle(error) }
                    }
                }.buttonStyle(.borderedProminent).controlSize(.large)
            }
        }
        .padding(24).frame(width: 374)
        .sheet(item: $page) { ProfilePages(page: $0, inbox: inbox, member: member) }
        .disabled(busy).interactiveDismissDisabled(busy)
        .task {
            do {
                stats = try await inbox.api.profile(member)
                if member.email != inbox.api.member.email { following = try await inbox.api.follows(member) }
            }
            catch { if !Task.isCancelled { handle(error) } }
        }
    }

    private func handle(_ error: Error) {
        if case ChatError.expired = error { inbox.expired = true }
        problem = errorText(error)
    }
}

struct RoomControls: View {
    let inbox: Inbox
    let room: Room
    @State private var confirming = false
    @State private var busy = false
    @State private var copied = false
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 9) {
            HStack {
                if room.isGroup, let invite = RoomInvite(room.id) {
                    Button(copied ? "링크 복사됨" : "초대 링크 복사", systemImage: copied ? "checkmark" : "link") {
                        NSPasteboard.general.clearContents()
                        copied = NSPasteboard.general.setString(invite.link.absoluteString, forType: .string)
                    }
                    ShareLink(item: invite.link) { Label("공유", systemImage: "square.and.arrow.up") }
                }
                Spacer()
                Button("방 나가기", systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) {
                    confirming = true
                }.foregroundStyle(.red)
            }
            if room.isGroup {
                Text("방 코드  \(room.id)").font(.caption.monospaced()).foregroundStyle(.secondary).textSelection(.enabled)
            }
            if let error { Text(error).foregroundStyle(.red) }
        }
        .disabled(busy)
        .alert("‘\(room.title)’에서 나갈까요?", isPresented: $confirming) {
            Button("취소", role: .cancel) {}
            Button("방 나가기", role: .destructive) {
                busy = true
                Task {
                    defer { busy = false }
                    do { try await inbox.leave(room) }
                    catch {
                        if case ChatError.expired = error { inbox.expired = true }
                        self.error = errorText(error)
                    }
                }
            }
        } message: {
            Text("작성 중인 글과 첨부 사진이 사라집니다. 마지막 참여자가 나가면 채팅방과 대화 내역이 삭제됩니다.")
        }
    }
}
