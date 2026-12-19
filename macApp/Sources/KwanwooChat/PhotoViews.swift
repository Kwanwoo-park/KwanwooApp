import SwiftUI
import UniformTypeIdentifiers

struct Thumbnail: View {
    let path: String
    let side: CGFloat
    var avatar = false
    @State private var photo: CGImage?
    @State private var failed = false

    var body: some View {
        Color.clear.frame(width: side, height: side)
            .background(.primary.opacity(avatar ? 0 : 0.08))
            .overlay {
                if let photo {
                    Image(decorative: photo, scale: 1).resizable().scaledToFill()
                } else if !avatar {
                    if failed { Image(systemName: "photo.badge.exclamationmark") }
                    else { ProgressView().controlSize(.small) }
                }
            }
            .clipped()
            .task(id: path) {
                photo = nil
                failed = false
                do {
                    let image = try await PhotoLoader.shared.load(path, pixels: Int(side * 2))
                    if !Task.isCancelled { photo = image }
                } catch { if !Task.isCancelled { failed = true } }
            }
    }
}

struct PhotoStrip: View {
    let input: Composer
    let ready: Bool
    let send: () -> Void
    var body: some View {
        HStack(spacing: 10) {
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    ForEach(input.attachments) { file in
                        Image(decorative: file.thumbnail, scale: 1)
                            .resizable().scaledToFill().frame(width: 54, height: 54)
                            .clipShape(RoundedRectangle(cornerRadius: 9))
                            .overlay(alignment: .topTrailing) {
                                Button("첨부 취소", systemImage: "xmark.circle.fill") {
                                    input.attachments.removeAll { $0.id == file.id }
                                }
                                .buttonStyle(.plain).labelStyle(.iconOnly)
                                .symbolRenderingMode(.palette).foregroundStyle(.white, .black.opacity(0.7))
                                .padding(2).help("첨부 취소")
                            }
                    }
                }
            }.frame(height: 62)
            if input.sending && input.sendingPhoto {
                ProgressView("사진 전송 중").controlSize(.small).frame(width: 95)
            } else {
                Button("사진 \(input.attachments.count)장 전송", action: send)
                    .buttonStyle(.borderedProminent).disabled(!ready)
            }
        }.disabled(input.importing || input.sending)
    }
}

struct AttachButton: View {
    let input: Composer
    @State private var picking = false

    var body: some View {
        Button("사진 첨부", systemImage: "photo.on.rectangle") { picking = true }
            .buttonStyle(.plain).labelStyle(.iconOnly).font(.system(size: 17)).foregroundStyle(.secondary)
            .help("사진 첨부 (⇧⌘P)").keyboardShortcut("p", modifiers: [.command, .shift])
            .disabled(input.importing || input.sending || input.attachments.count >= Attachment.limit)
            .fileImporter(isPresented: $picking, allowedContentTypes: [.jpeg, .png, .gif], allowsMultipleSelection: true) { result in
                switch result {
                case .success(let urls): Task { await input.attach(urls) }
                case .failure: input.error = "사진을 열지 못했습니다."
                }
            }
    }
}

struct PhotoGrid: View {
    let paths: [String]
    @State private var selection: Int?
    var body: some View {
        let side: CGFloat = paths.count == 1 ? 184 : (paths.count <= 4 ? 96 : 63)
        let columns = paths.count == 1 ? 1 : (paths.count <= 4 ? 2 : 3)
        LazyVGrid(columns: Array(repeating: GridItem(.fixed(side), spacing: 4), count: columns), spacing: 4) {
            ForEach(paths.indices, id: \.self) { index in
                Button { selection = index } label: {
                    Thumbnail(path: paths[index], side: side)
                        .clipShape(RoundedRectangle(cornerRadius: 7))
                }.buttonStyle(.plain).accessibilityLabel("사진 \(index + 1) 확대")
            }
        }
        .frame(width: (side + 4) * CGFloat(columns) - 4)
        .sheet(isPresented: Binding(get: { selection != nil }, set: { if !$0 { selection = nil } })) {
            PhotoViewer(paths: paths, start: selection ?? 0)
        }
    }
}

struct PhotoViewer: View {
    let paths: [String]
    @State private var index: Int
    @State private var zoom: CGFloat = 1
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var animated = false
    @State private var playing = false
    @State private var photo: CGImage?
    @State private var failed = false
    @State private var revision = 0
    @Environment(\.dismiss) private var dismiss

    init(paths: [String], start: Int) {
        self.paths = paths
        _index = State(initialValue: start)
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Button("이전 사진", systemImage: "chevron.left") { index -= 1 }
                    .keyboardShortcut(.leftArrow, modifiers: []).disabled(index == 0)
                Text("\(index + 1) / \(paths.count)").monospacedDigit()
                Button("다음 사진", systemImage: "chevron.right") { index += 1 }
                    .keyboardShortcut(.rightArrow, modifiers: []).disabled(index + 1 >= paths.count)
                Spacer()
                if animated {
                    Button(playing ? "일시 정지" : "재생", systemImage: playing ? "pause.fill" : "play.fill") { playing.toggle() }
                }
                Button("축소", systemImage: "minus.magnifyingglass") { zoom /= 2 }.disabled(zoom <= 1)
                Text("\(Int(zoom * 100))%").monospacedDigit()
                Button("확대", systemImage: "plus.magnifyingglass") { zoom *= 2 }.disabled(zoom >= 4)
                Divider().frame(height: 16)
                Button("닫기", systemImage: "xmark") { dismiss() }.keyboardShortcut(.cancelAction)
            }.labelStyle(.iconOnly).buttonStyle(.plain).padding(16)
            ZStack {
                Color.black
                if let photo {
                    GeometryReader { geo in
                        ScrollView([.horizontal, .vertical]) {
                            Image(decorative: photo, scale: 1).resizable().scaledToFit()
                                .frame(width: geo.size.width * zoom, height: geo.size.height * zoom)
                                .onTapGesture(count: 2) { zoom = zoom == 1 ? 2 : 1 }
                        }.defaultScrollAnchor(.center).id(index)
                    }
                } else if failed {
                    Button("사진 다시 불러오기") { revision += 1 }
                } else { ProgressView().colorScheme(.dark) }
            }
        }
        .frame(width: 662, height: 442)
        .task(id: "\(index)-\(revision)") {
            guard paths.indices.contains(index) else { dismiss(); return }
            photo = nil
            zoom = 1
            failed = false
            do {
                animated = false
                let sequence = try await PhotoLoader.shared.viewer(paths[index])
                try Task.checkCancellation()
                animated = sequence.count > 1
                playing = animated && !reduceMotion
                var position = 0
                repeat {
                    let frame = try await sequence.frame(position)
                    try Task.checkCancellation()
                    photo = frame.image
                    guard animated else { break }
                    try await Task.sleep(for: .seconds(frame.delay))
                    while !playing { try await Task.sleep(for: .milliseconds(120)) }
                    position = (position + 1) % sequence.count
                } while !Task.isCancelled
            } catch { if !Task.isCancelled { failed = true } }
        }
    }
}

struct GalleryView: View {
    let conversation: Conversation
    @Environment(\.dismiss) private var dismiss
    @State private var photos: [RoomGallery.Item] = []
    @State private var cursor: Int?
    @State private var selected: RoomGallery.Item?
    @State private var busy = false
    @State private var error: String?

    private var visible: [RoomGallery.Item] {
        photos.filter { !conversation.hidden($0.messageId) && conversation.message($0.messageId)?.deleted != true }
    }

    var body: some View {
        let items = visible
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("주고받은 사진").font(.title2.bold())
                Spacer()
                if busy { ProgressView().controlSize(.small) }
                Button("새로고침", systemImage: "arrow.clockwise") { Task { await load(reset: true) } }.disabled(busy)
                Button("닫기", systemImage: "xmark") { dismiss() }.keyboardShortcut(.cancelAction)
            }.labelStyle(.iconOnly).buttonStyle(.plain)
            if let error { Text(error).foregroundStyle(.red) }
            ScrollView {
                LazyVGrid(columns: Array(repeating: GridItem(.fixed(109), spacing: 6), count: 4), spacing: 6) {
                    ForEach(items) { item in
                        Button { selected = item } label: {
                            Thumbnail(path: item.imgSrc, side: 109).clipShape(RoundedRectangle(cornerRadius: 8))
                        }
                        .buttonStyle(.plain)
                        .help("\(item.senderName ?? "")  \(item.sentAt?.prefix(10) ?? "")")
                        .contextMenu {
                            Button("대화에서 보기") {
                                conversation.destination = MessageDestination(id: item.messageId)
                                dismiss()
                            }
                        }
                    }
                }
                if cursor != nil {
                    Button("더 보기") { Task { await load(reset: false) } }.disabled(busy).padding()
                }
            }
            .overlay {
                if !busy && error == nil && items.isEmpty {
                    Text("주고받은 사진이 없습니다.").foregroundStyle(.secondary)
                }
            }
        }
        .padding(20).frame(width: 508, height: 424)
        .task { await load(reset: true) }
        .sheet(item: $selected) { item in
            PhotoViewer(paths: items.map(\.imgSrc), start: items.firstIndex(where: { $0.id == item.id }) ?? 0)
        }
        .onChange(of: items.map(\.id)) { _, _ in selected = nil }
    }

    private func load(reset: Bool) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        error = nil
        do {
            let page = try await conversation.api.gallery(conversation.room.id, cursor: reset ? nil : cursor)
            if reset { photos = [] }
            var ids = Set(photos.map(\.id))
            photos += page.images.filter { ids.insert($0.id).inserted }
            cursor = page.nextCursor
        } catch { self.error = conversation.showError(error) }
    }
}
