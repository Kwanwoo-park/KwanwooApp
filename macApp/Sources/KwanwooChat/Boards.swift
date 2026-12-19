import SwiftUI

struct Post: Decodable, Identifiable {
    let id: Int
    let content: String?
    let member: Member
    let img: [ImageRecord]?
    let registerTime: String?
}

struct PostPage: Decodable {
    let boards: [Post]
    let nextCursor: Int?
    let nextBefore: String?
}

struct PostPreview: Decodable {
    let boardId: Int
    let author, content, thumbnailUrl: String?
}

extension ChatAPI {
    func posts(_ email: String?, query: String, cursor: Int, before: String?) async throws -> PostPage {
        var params = ["cursor": String(cursor), "limit": "15"]
        params["email"] = email
        params["before"] = before
        if email == nil { params["query"] = query.trimmed }
        return try await call(email == nil ? "/api/board/search" : "/api/board/member/detail", query: params)
    }

    func post(_ id: Int) async throws -> Post {
        struct Detail: Decodable { let board: Post }
        let value: Detail = try await call("/api/board/detail", query: ["id": String(id)])
        return value.board
    }

    func previews(_ ids: [Int]) async throws -> [PostPreview] {
        try await call("/api/board/shared-previews", query: ["ids": ids.map(String.init).joined(separator: ",")])
    }

    func share(_ postID: Int, room: String, key: UUID) async throws {
        struct Receipt: Decodable { let result: Int; let id: UUID }
        let reply = try await write("/api/chat/message/share-board", fields: [
            "roomId": .text(room), "boardId": .number(postID), "id": .text(key.uuidString.lowercased())])
        let receipt = try JSONDecoder().decode(Receipt.self, from: reply.data)
        guard receipt.result == 1, receipt.id == key else { throw ChatError.invalidResponse }
    }
}

struct BoardsView: View {
    let inbox: Inbox
    var destination: Room?
    var author: Member?
    @State private var work = WorkState()
    @State private var query = ""
    @State private var posts: [Post] = []
    @State private var cursor = 0
    @State private var before: String?
    @State private var more = false
    @State private var opening: Post?
    @State private var sharing: Post?
    @State private var requests: [Int: UUID] = [:]
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ToolSheet(title: destination.map { "게시글 공유 · " + $0.title } ?? "작성 게시글", work: work) {
            if author == nil {
                HStack {
                    TextField("게시글 검색", text: $query).onSubmit { load(false) }
                    Button("검색") { load(false) }
                }
            }
            if posts.isEmpty && !work.busy { Text("표시할 게시글이 없습니다.").foregroundStyle(.secondary) }
            ForEach(posts) { post in
                HStack(spacing: 12) {
                    Button { opening = post } label: {
                        HStack {
                            if let image = post.img?.first {
                                Thumbnail(path: image.imgSrc, side: 54).clipShape(RoundedRectangle(cornerRadius: 7))
                            }
                            VStack(alignment: .leading, spacing: 5) {
                                Text(post.member.displayName + " · " + (post.registerTime?.shortStamp ?? ""))
                                    .font(.caption).foregroundStyle(.secondary)
                                Text(verbatim: post.content?.nonempty ?? "사진 게시글").lineLimit(3).multilineTextAlignment(.leading)
                            }
                            Spacer()
                        }.contentShape(Rectangle())
                    }.buttonStyle(.plain)
                    if destination != nil { Button("공유") { sharing = post } }
                }
                Divider()
            }
            if more { Button("더 보기") { load(true) } }
        }
        .onAppear { load(false) }
        .sheet(item: $opening) { PostDetail(api: inbox.api, id: $0.id, expired: { inbox.expired = true }) }
        .alert("‘\(destination?.title ?? "")’에 이 게시글을 공유할까요?",
               isPresented: Binding(get: { sharing != nil }, set: { if !$0 { sharing = nil } }),
               presenting: sharing) { post in
            Button("취소", role: .cancel) {}
            Button("공유") {
                guard let room = destination else { return }
                work.run(inbox) {
                    let id = requests[post.id] ?? UUID()
                    requests[post.id] = id
                    try await inbox.api.share(post.id, room: room.id, key: id)
                    inbox.active?.notice = "게시글을 공유했습니다."
                    dismiss()
                }
            }
        } message: { Text(verbatim: String(($0.content ?? "사진 게시글").prefix(120))) }
    }

    private func load(_ next: Bool) {
        guard query.trimmed.utf16.count <= 255 else { work.problem = "검색어는 최대 255자입니다."; return }
        work.run(inbox) {
            let page = try await inbox.api.posts(author?.email, query: query, cursor: next ? cursor : 0,
                                                 before: next ? before : nil)
            if !next { posts = [] }
            var ids = Set(posts.map(\.id))
            posts += page.boards.filter { ids.insert($0.id).inserted }
            cursor = max(0, (page.nextCursor ?? 0) - 1)
            before = page.nextBefore?.nonempty
            more = !page.boards.isEmpty && (cursor > 0 || before != nil)
        }
    }
}

struct PostDetail: View {
    let api: ChatAPI
    let id: Int
    let expired: () -> Void
    @State private var post: Post?
    @State private var work = WorkState()
    var body: some View {
        ToolSheet(title: "공유 게시글", work: work) {
            if let post {
                Text(post.member.displayName).font(.headline)
                Text(post.registerTime?.shortStamp ?? "").font(.caption).foregroundStyle(.secondary)
                if let images = post.img, !images.isEmpty { PhotoGrid(paths: images.map(\.imgSrc)) }
                Text(verbatim: post.content ?? "").textSelection(.enabled)
            }
        }.task {
            work.busy = true
            defer { work.busy = false }
            do { post = try await api.post(id) }
            catch {
                if case ChatError.expired = error { expired() }
                work.problem = errorText(error)
            }
        }
    }
}

struct SharedPost: View {
    let conversation: Conversation
    let id: Int
    @State private var showing = false
    var body: some View {
        let card = conversation.postPreviews[id]
        Button { showing = true } label: {
            HStack {
                if let path = card?.thumbnailUrl {
                    Thumbnail(path: path, side: 55).clipShape(RoundedRectangle(cornerRadius: 8))
                }
                VStack(alignment: .leading, spacing: 6) {
                    Label(card?.author.map { $0 + "님의 게시글" } ?? "공유한 게시글", systemImage: "doc.richtext")
                        .font(.caption.bold())
                    Text(verbatim: card?.content?.nonempty ?? "게시글 열기").lineLimit(3)
                }
                Image(systemName: "chevron.right")
            }.frame(maxWidth: 242, alignment: .leading).contentShape(Rectangle())
        }.buttonStyle(.plain)
        .sheet(isPresented: $showing) {
            PostDetail(api: conversation.api, id: id, expired: { _ = conversation.showError(ChatError.expired) })
        }
    }
}
