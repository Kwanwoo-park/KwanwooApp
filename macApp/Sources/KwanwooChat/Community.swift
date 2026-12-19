import SwiftUI

struct FollowPage: Decodable {
    struct Relation: Decodable { let follower, following: Member }
    let follower, following: [Relation]?
    let nextCursor: Int
    var next: Int? { nextCursor > 1 ? nextCursor - 1 : nil }
}

extension ChatAPI {
    func contacts(_ email: String, following: Bool, page: Int) async throws -> FollowPage {
        try await call("/api/follow/" + (following ? "following" : "follower"),
                       query: ["email": email, "cursor": String(page), "limit": "100"])
    }

    func follows(_ person: Member) async throws -> Bool {
        var index = 0
        while true {
            let page = try await contacts(member.email, following: true, page: index)
            guard let list = page.following, !list.isEmpty else { return false }
            if list.contains(where: { $0.following.email == person.email }) { return true }
            guard let next = page.next, next > index else { return false }
            index = next
        }
    }

    func follow(_ person: Member, enabled: Bool) async throws -> Bool {
        struct Change: Decodable { let result: Int; let following: Bool }
        let value: Change = try await call("/api/follow", body: ["email": person.email], method: enabled ? "POST" : "DELETE")
        guard value.result > 0 else { throw ChatError.invalidResponse }
        return value.following
    }

    func reportMember(_ person: Member, reason: ReportReason, detail: String, body: String) async throws {
        struct Created: Decodable { let result: Int }
        var fields = ["targetType": "MEMBER", "targetId": person.email, "reason": reason.rawValue,
                      "snapshot": person.displayName, "description": body.trimmed]
        if reason == .other { fields["reasonDetail"] = detail.trimmed }
        let value: Created = try await call("/api/report", body: fields)
        guard value.result > 0 else { throw ChatError.invalidResponse }
    }
}

enum ProfilePage: String, Identifiable {
    case followers = "팔로워", following = "팔로잉", posts = "작성 게시글", report = "회원 신고"
    var id: String { rawValue }
}

struct ProfilePages: View {
    let page: ProfilePage
    let inbox: Inbox
    let member: Member
    @Environment(\.dismiss) private var dismiss
    @State private var work = WorkState()
    @State private var list = [Member]()
    @State private var next: Int?
    @State private var reason: ReportReason?
    @State private var detail = ""
    @State private var text = ""
    @State private var submitted = false
    @State private var viewing: Member?

    var body: some View {
        if page == .posts {
            BoardsView(inbox: inbox, author: member)
        } else {
            ToolSheet(title: member.displayName + " · " + page.rawValue, work: work) {
                if page == .report { report }
                else {
                    if list.isEmpty && !work.busy { Text("목록이 비어 있습니다.").foregroundStyle(.secondary) }
                    ForEach(list) { person in
                        Button { viewing = person } label: {
                            HStack {
                                Avatar(title: person.displayName, size: 33, path: person.profile)
                                Text(person.displayName)
                                Spacer()
                                Text(person.email).foregroundStyle(.secondary)
                            }.contentShape(Rectangle())
                        }.buttonStyle(.plain)
                    }
                    if let next { Button("더 보기") { load(next) } }
                }
            }
            .onAppear { if page != .report { load(0) } }
            .sheet(item: $viewing) { person in
                ProfileView(inbox: inbox, member: person) { dismiss() }
            }
        }
    }

    private func load(_ index: Int) {
        work.run(inbox) {
            let data = try await inbox.api.contacts(member.email, following: page == .following, page: index)
            if index == 0 { list = [] }
            var ids = Set(list.map(\.email))
            let people = page == .following ? data.following?.map(\.following) : data.follower?.map(\.follower)
            list += (people ?? []).filter { ids.insert($0.email).inserted }
            next = data.next
        }
    }

    @ViewBuilder private var report: some View {
        if !submitted {
            Picker("신고 사유", selection: $reason) {
                Text("선택해 주세요").tag(nil as ReportReason?)
                ForEach(ReportReason.allCases, id: \.self) { Text($0.title).tag(Optional($0)) }
            }
            if reason == .other { TextField("기타 사유 (최대 200자)", text: $detail) }
            TextField("신고 내용 (최대 1,000자)", text: $text, axis: .vertical).lineLimit(5...9)
            Text("제출하면 대상 회원의 정보와 신고 내용이 관리자에게 전달됩니다.").font(.callout)
            Button("신고 제출") {
                guard let reason else { return }
                work.run(inbox, success: "신고를 접수했습니다.") {
                    try await inbox.api.reportMember(member, reason: reason, detail: detail, body: text)
                    submitted = true
                }
            }.disabled(reason == nil || !(1...1000).contains(text.trimmed.utf16.count) ||
                       (reason == .other && !(1...200).contains(detail.trimmed.utf16.count)))
        }
    }
}
