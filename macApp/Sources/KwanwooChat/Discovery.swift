import SwiftUI

func highlighted(_ text: String, term: String) -> AttributedString {
    var value = AttributedString(text)
    guard !term.isEmpty else { return value }
    var cursor = value.startIndex
    while cursor < value.endIndex, let range = value[cursor...].range(of: term, options: .caseInsensitive) {
        value[range].backgroundColor = Color.yellow.opacity(0.45)
        cursor = range.upperBound
    }
    return value
}

struct WebResource: Identifiable {
    let source: String
    let url: URL
    var id: String { source + "-" + url.absoluteString }
    var file: Bool {
        ["pdf","zip","txt","csv","doc","docx","xls","xlsx","ppt","pptx","hwp","hwpx","gz","7z","mp3","mp4",
         "jpg","jpeg","png","webp"].contains(url.pathExtension.lowercased())
    }

    static func parse(_ message: MessageLink) -> [Self] {
        let links = message.text.matches(of: /https?:\/\/[^\s<>"']+/.ignoresCase())
        return links.compactMap { hit in
            guard let url = URL(string: String(hit.output)), url.host != nil, url.user == nil, url.password == nil else { return nil }
            return Self(source: message.id, url: url)
        }
    }
}

extension ChatAPI {
    func findMessages(_ text: String) async throws -> [MessageLink] {
        struct Section: Decodable {
            struct Hit: Decodable { let type, id, label: String; let messageId: String? }
            let items: [Hit]
        }
        let sections: [Section] = try await call("/api/studio/discover", query: ["query": text.trimmed, "scope": "CHAT"])
        return sections.flatMap(\.items).compactMap { item in
            guard item.type == "CHAT", let id = item.messageId else { return nil }
            return MessageLink(id: id, text: item.label, room: item.id, folder: nil, sentAt: nil)
        }
    }

    func resources(_ room: String, page: Int) async throws -> [MessageLink] {
        try await call("/api/studio/rooms/\(key(room))/resources", query: ["page": String(page)])
    }
}

struct ResourceView: View {
    let inbox: Inbox
    let room: Room
    @Environment(\.dismiss) private var dismiss
    @State private var work = WorkState()
    @State private var results: [WebResource] = []
    @State private var page = 0
    @State private var more = false

    var body: some View {
        ToolSheet(title: "링크 자료함 · " + room.title, work: work, reload: { load(0) }) {
            ForEach([true, false], id: \.self) { file in
                let matches = results.filter { $0.file == file }
                Text("\(file ? "파일" : "웹") 링크 \(matches.count)").font(.headline)
                ForEach(matches) { item in
                    HStack {
                        Link(item.url.absoluteString, destination: item.url).lineLimit(2)
                        Spacer()
                        Button("원문") {
                            do {
                                try inbox.openMessage(room: room.id, message: item.source)
                                dismiss()
                            } catch { work.problem = errorText(error) }
                        }
                    }
                }
                Divider()
            }
            if more { Button("더 보기") { load(page + 1) } }
        }.onAppear { load(0) }
    }

    private func load(_ index: Int) {
        work.run(inbox) {
            let messages = try await inbox.api.resources(room.id, page: index)
            if index == 0 { results = [] }
            var ids = Set(results.map(\.id))
            results += messages.flatMap(WebResource.parse).filter { ids.insert($0.id).inserted }
            more = messages.count == 30
            page = index
        }
    }
}
