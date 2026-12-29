import SwiftUI

struct ChatView: View {
    let inbox: Inbox
    let conversation: Conversation
    @Environment(\.scenePhase) private var phase
    @State private var bottomVisible = true
    @State private var newMessages = false
    @State private var syncRevision = 0
    @State private var action: MessageSelection?
    @State private var browser: BrowseMode?
    @State private var highlighted: String?
    @State private var gallery = false
    @State private var tools = false
    @State private var tool: RoomTool?
    @State private var profile: Member?

    private var ready: Bool { inbox.channel != nil && conversation.connected }
    private var latest: Message? { conversation.messages.last }
    private var visible: Bool { phase == .active && !inbox.minimized && inbox.calls.session?.compact != false }
    private var reading: Bool { visible && bottomVisible }
    private var visibleID: String? {
        reading && ready ? latest?.id : nil
    }

    var body: some View {
        VStack(spacing: 0) {
            header
                .sheet(isPresented: $tools) { ClientPanel(inbox: inbox, chat: conversation) }
                .onChange(of: conversation.input.text) { _, text in
                    if visible && !text.isEmpty { inbox.client.typing(conversation.room.id) }
                }
            if let hint = inbox.client.hint(conversation.room.id).nonempty {
                Text(hint).font(.caption).foregroundStyle(.secondary).padding(4)
            }
            Divider()
            let settings = inbox.planner.row(conversation.room.id)
            if let text = settings.notice, let id = settings.noticeId,
               !conversation.hidden(id), conversation.message(id)?.deleted != true {
                Button {
                    conversation.destination = MessageDestination(id: id)
                } label: {
                    Label(conversation.message(id)?.text ?? text, systemImage: "megaphone")
                        .lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 18).padding(.vertical, 9).background(Color.brand.opacity(0.07))
                }.buttonStyle(.plain)
            }
            if let error = conversation.error {
                HStack {
                    Text(error).font(.callout)
                    Spacer()
                    Button("다시 시도") {
                        if inbox.channel == nil { Task { await conversation.preview() } }
                        else if conversation.connected { Task { await conversation.older() } }
                        else { syncRevision += 1 }
                    }
                }.padding(12).background(.orange.opacity(0.09))
            }
            history
            let waiting = inbox.client.outbox[conversation.room.id] ?? []
            if let first = waiting.first {
                HStack {
                    Text("전송 대기 \(waiting.count) · " + first.message).lineLimit(1)
                    Spacer()
                    if inbox.client.failed.contains(first.id) {
                        Button("다시 시도") { inbox.client.failed.remove(first.id) }
                    }
                    Button("취소") { inbox.client.discard(first, store: inbox.offline.store) }
                }.font(.caption).padding(.horizontal)
            }
            ComposerView(input: conversation.input, ready: ready, queue: inbox.client.enabled && (!ready || !waiting.isEmpty),
                         send: {
                if ready && waiting.isEmpty { conversation.send() }
                else { inbox.client.queue(conversation, store: inbox.offline.store) }
            }, sendPhotos: conversation.sendPhotos)
        }
        .sheet(item: $action) { MessageDialog(selection: $0, conversation: conversation) }
        .sheet(item: $browser) { MessageBrowser(inbox: inbox, mode: $0) }
        .sheet(isPresented: $gallery) { GalleryView(conversation: conversation) }
        .sheet(item: $tool) { RoomTools(inbox: inbox, conversation: conversation, tool: $0) }
        .sheet(item: $profile) { ProfileView(inbox: inbox, member: $0) }
        .task(id: visible) {
            if visible { await conversation.refreshVisible() }
        }
        .overlay(alignment: .top) {
            if let notice = conversation.notice {
                Text(notice).font(.callout).padding(.horizontal, 15).padding(.vertical, 9)
                    .background(.regularMaterial, in: Capsule()).shadow(color: .black.opacity(0.10), radius: 5)
                    .padding(.top, 75).allowsHitTesting(false)
            }
        }
        .task(id: conversation.notice) {
            guard conversation.notice != nil else { return }
            do { try await Task.sleep(for: .seconds(3)) } catch { return }
            conversation.notice = nil
        }
        .task(id: inbox.channel.map(ObjectIdentifier.init)) {
            conversation.connected = false
            guard let channel = inbox.channel else {
                await conversation.preview()
                return
            }
            await conversation.sync(channel)
        }
        .task(id: syncRevision) {
            if syncRevision > 0, let channel = inbox.channel {
                await conversation.sync(channel)
            }
        }
        .task(id: conversation.connected) {
            if conversation.connected { await conversation.restoreReference() }
        }
        .onChange(of: reading, initial: true) { _, visible in
            if inbox.active === conversation { inbox.foregroundRoom = visible ? conversation.room.id : nil }
        }
        .task(id: visibleID) {
            let boundary = visibleID
            guard boundary != nil else {
                await conversation.read(nil)
                return
            }
            while !Task.isCancelled {
                do { try await Task.sleep(for: .milliseconds(450)) } catch { return }
                await conversation.read(boundary)
                do { try await Task.sleep(for: .seconds(55)) } catch { return }
            }
        }
        .onDisappear { Task { await conversation.read(nil) } }
    }

    private var connectionText: String {
        if ready { return "연결됨" }
        if inbox.channel == nil { return inbox.connectionStatus }
        return conversation.error == nil ? "대화 불러오는 중" : "연결 대기 중"
    }

    private var header: some View {
        let room = conversation.presentRoom
        return HStack(spacing: 11) {
            Button {
                if !room.isGroup, let peer = room.participants?.first { profile = peer }
                else { browser = .info(room.id) }
            } label: {
                Avatar(title: room.title, group: room.isGroup, size: 37, path: room.participants?.first?.profile)
            }.buttonStyle(.plain).help(room.isGroup ? "채팅방 정보" : "프로필 보기")
            VStack(alignment: .leading, spacing: 4) {
                Text(room.title).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                HStack(spacing: 5) {
                    Circle().fill(ready ? Color.green : .orange).frame(width: 7, height: 7)
                    Text(connectionText)
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            if room.isGroup, let members = room.participants {
                Label("\(members.count + 1)명", systemImage: "person.2")
                    .foregroundStyle(.secondary).fixedSize()
            }
            CallMenu(calls: inbox.calls, room: room)
            Button("주고받은 사진", systemImage: "photo.stack") { gallery = true }
                .buttonStyle(.plain).labelStyle(.iconOnly).help("주고받은 사진")
            Button("파일 · 초안 · 통화 이어받기", systemImage: "paperclip") { tools = true }
                .help("파일 · 초안 · 통화 이어받기")
            Button("대화 검색", systemImage: "magnifyingglass") { browser = .search(conversation.room.id) }
                .buttonStyle(.plain).labelStyle(.iconOnly).keyboardShortcut("f").help("대화 검색 (⌘F)")
            Button("고정 메시지 및 방 정보", systemImage: "info.circle") { browser = .info(conversation.room.id) }
                .buttonStyle(.plain).labelStyle(.iconOnly).help("고정 메시지 및 방 정보")
            Menu {
                ForEach(RoomTool.allCases) { item in
                    Button(item.rawValue, systemImage: item.icon) { tool = item }
                }
            } label: { Image(systemName: "ellipsis.circle").font(.system(size: 16)) }
                .menuStyle(.borderlessButton).menuIndicator(.hidden).fixedSize().help("방 설정 및 협업")
        }.padding(.horizontal, 23).padding(.vertical, 15)
    }

    private var history: some View {
        ScrollViewReader { reader in
            GeometryReader { viewport in
                let height = viewport.size.height
                ScrollView {
                    LazyVStack(spacing: 12) {
                        if conversation.before != nil {
                            Button("이전 대화 보기") {
                                let first = conversation.messages.first?.id
                                Task {
                                    await conversation.older()
                                    if let first { reader.scrollTo(first, anchor: .top) }
                                }
                            }
                            .buttonStyle(.link).disabled(conversation.loadingOlder)
                        }
                        let items = conversation.messages
                        let unread = conversation.firstUnreadID
                        ForEach(Array(items.enumerated()), id: \.element.id) { index, message in
                            VStack(spacing: 14) {
                                if index == 0 || items[index-1].registerTime.prefix(10) != message.registerTime.prefix(10) {
                                    Text(String(message.registerTime.prefix(10)).replacingOccurrences(of: "-", with: ". "))
                                        .font(.caption.weight(.medium)).foregroundStyle(.secondary)
                                        .padding(.vertical, 4)
                                }
                                if message.id == unread {
                                    HStack {
                                        Rectangle().frame(height: 1)
                                        Text("읽지 않은 메시지").font(.caption).fixedSize()
                                        Rectangle().frame(height: 1)
                                    }.foregroundStyle(Color.brand)
                                }
                                Bubble(message: message, conversation: conversation, profile: $profile) { selection in
                                    action = selection
                                }
                                .onGeometryChange(for: Bool.self) { proxy in
                                    let bounds = proxy.frame(in: .named("history"))
                                    return bounds.maxY > 0 && bounds.minY < height
                                } action: { visible in
                                    if visible { conversation.visibleMessages.insert(message.id) }
                                    else { conversation.visibleMessages.remove(message.id) }
                                }
                                .onDisappear { conversation.visibleMessages.remove(message.id) }
                                .background {
                                    if highlighted == message.id {
                                        RoundedRectangle(cornerRadius: 11).fill(.yellow.opacity(0.22)).padding(-5)
                                    }
                                }
                            }
                            .id(message.id)
                        }
                    }.padding(.horizontal, 22).padding(.top, 16)
                    Color.clear.frame(height: 14).id("bottom")
                        .onGeometryChange(for: Bool.self) { proxy in
                            proxy.frame(in: .named("history")).minY <= height + 10
                        } action: { visible in
                            bottomVisible = visible
                            if visible { newMessages = false }
                        }
                }
                .coordinateSpace(name: "history")
                .defaultScrollAnchor(.bottom)
                .task(id: conversation.destination) {
                    guard let target = conversation.destination else { return }
                    do {
                        try await conversation.locate(target.id)
                        try Task.checkCancellation()
                        highlighted = target.id
                        await Task.yield()
                        withAnimation { reader.scrollTo(target.id, anchor: .center) }
                        try await Task.sleep(for: .seconds(2))
                    } catch {
                        if !Task.isCancelled { conversation.notice = conversation.showError(error) }
                    }
                    if conversation.destination == target {
                        highlighted = nil
                        conversation.destination = nil
                    }
                }
                .overlay {
                    if conversation.messages.isEmpty && conversation.error == nil {
                        if ready { Text("첫 메시지를 보내 보세요.").foregroundStyle(.secondary) }
                        else { ProgressView().controlSize(.small) }
                    }
                }
                .overlay(alignment: .bottom) {
                    if newMessages {
                        Button("새 메시지", systemImage: "arrow.down") {
                            withAnimation { reader.scrollTo("bottom", anchor: .bottom) }
                        }.buttonStyle(.borderedProminent).padding(.bottom, 8)
                    }
                }
                .onChange(of: latest?.id) { previous, _ in
                    guard conversation.destination == nil else { return }
                    if previous == nil || bottomVisible || latest?.sender == inbox.api.member.email {
                        reader.scrollTo("bottom", anchor: .bottom)
                    } else { newMessages = true }
                }
            }
        }
    }
}

private struct Bubble: View {
    let message: Message
    let conversation: Conversation
    @Binding var profile: Member?
    let present: (MessageSelection) -> Void
    private var mine: Bool { message.sender == conversation.api.member.email }

    private var menu: some View {
        MessageMenu(conversation: conversation, message: message) {
            present(MessageSelection(message: message, action: $0))
        }
    }

    var body: some View {
        if !message.actionable {
            Text(message.text).foregroundStyle(.secondary).font(.callout)
        } else {
            HStack(alignment: .bottom, spacing: 6) {
                if mine { Spacer(minLength: 12); controls }
                VStack(alignment: mine ? .trailing : .leading, spacing: 5) {
                    if !mine {
                        if let member = conversation.author(of: message) {
                            Button { profile = member } label: {
                                HStack(spacing: 6) {
                                    Avatar(title: member.displayName, size: 22, path: member.profile)
                                    Text(member.displayName).lineLimit(1)
                                }
                            }.buttonStyle(.plain).font(.caption.weight(.medium)).help("프로필 보기")
                        } else {
                            Text(message.author).foregroundStyle(.secondary).font(.caption.weight(.medium))
                        }
                    }
                    bubbleContent
                        .foregroundStyle(mine ? .white : Color.primary)
                        .background(mine ? Color.brand : Color.primary.opacity(0.065),
                                    in: RoundedRectangle(cornerRadius: 15))
                        .contextMenu { menu }
                    if let reactions = conversation.reactions[message.id], !reactions.counts.isEmpty {
                        Button { present(MessageSelection(message: message, action: .react)) } label: {
                            Text(Reactions.choices.compactMap { emoji in
                                reactions.counts[emoji].map { "\(emoji) \($0)" }
                            }.joined(separator: "  "))
                            .font(.caption).padding(.horizontal, 7).padding(.vertical, 4)
                            .background(Color.brand.opacity(0.10), in: Capsule())
                        }.buttonStyle(.plain)
                    }
                }
                if !mine { controls; Spacer(minLength: 12) }
            }
        }
    }

    @ViewBuilder private var bubbleContent: some View {
        let web = ChatWebText(message.text, enabled: message.type == "TALK" && !message.moderated && message.sharedBoardId == nil)
        let insets = EdgeInsets(top: 10, leading: 13, bottom: 10, trailing: 13)
        if let destination = web.onlyURL, message.replyToId == nil {
            Link(destination: destination) {
                Text(verbatim: message.text).underline()
                    .font(.system(size: 14)).lineSpacing(3)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(insets).contentShape(Rectangle())
            }.buttonStyle(.plain)
        } else {
            VStack(alignment: .leading, spacing: 8) {
                if let reference = message.replyToId { quote(reference) }
                if let post = message.sharedBoardId {
                    SharedPost(conversation: conversation, id: post)
                } else if !message.photos.isEmpty {
                    PhotoGrid(paths: message.photos)
                } else {
                    Text(web.content)
                        .tint(mine ? .white : Color.accentColor)
                        .font(.system(size: 14)).lineSpacing(3)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }.padding(insets)
        }
    }

    private var controls: some View {
        VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
            Menu { menu } label: {
                Image(systemName: "ellipsis").font(.system(size: 14, weight: .semibold)).frame(width: 22, height: 18)
            }
            .menuStyle(.borderlessButton).menuIndicator(.hidden).fixedSize()
            .accessibilityLabel("메시지 메뉴").help("메시지 메뉴")
            if message.edited == true {
                Text(message.editedByAdmin == true ? "관리자 수정" : "수정됨").font(.caption2)
            }
            Text(message.registerTime.chatTime).font(.caption2).monospacedDigit()
        }
        .foregroundStyle(.secondary).fixedSize().padding(.bottom, 2)
    }

    private func quote(_ id: String) -> some View {
        let source = conversation.message(id)
        let unavailable = source?.deleted == true || conversation.hidden(id)
        return Button {
            conversation.destination = MessageDestination(id: id)
        } label: {
            HStack(spacing: 8) {
                RoundedRectangle(cornerRadius: 1).fill(.foreground).frame(width: 2, height: 30)
                VStack(alignment: .leading, spacing: 3) {
                    Text(unavailable ? "인용 답장" : source?.author ?? "인용한 메시지").font(.caption.bold())
                    Text(unavailable ? "원본을 볼 수 없습니다." : source?.text ?? "원본 보기")
                        .font(.callout).lineLimit(1)
                }
            }
            .foregroundStyle(mine ? Color.white.opacity(0.86) : .secondary)
        }.buttonStyle(.plain).disabled(unavailable)
    }
}

private struct ComposerView: View {
    @Bindable var input: Composer
    let ready: Bool
    let queue: Bool
    let send: () -> Void
    let sendPhotos: () -> Void
    @FocusState private var editing: Bool

    var body: some View {
        let count = input.draft.text.utf16.count
        VStack(alignment: .leading, spacing: 8) {
            if let reply = input.reply {
                HStack(spacing: 9) {
                    Image(systemName: "arrowshape.turn.up.left.fill").foregroundStyle(Color.brand)
                    VStack(alignment: .leading, spacing: 3) {
                        Text("\(reply.author)에게 답장").font(.caption.bold())
                        Text(verbatim: reply.text).font(.callout).lineLimit(1).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("답장 취소", systemImage: "xmark.circle.fill") { input.reply = nil }
                        .labelStyle(.iconOnly).buttonStyle(.plain).disabled(input.sending)
                        .foregroundStyle(.secondary).help("답장 취소")
                }.padding(.horizontal, 8)
            }
            if input.importing { ProgressView("사진 준비 중").controlSize(.small) }
            if !input.attachments.isEmpty {
                PhotoStrip(input: input, ready: ready, send: sendPhotos)
            }
            if let error = input.error {
                Text(error).font(.callout).foregroundStyle(.red)
            }
            HStack(alignment: .bottom, spacing: 10) {
                AttachButton(input: input).padding(.bottom, 7)
                TextField("메시지 입력", text: $input.text, axis: .vertical)
                    .textFieldStyle(.plain).font(.system(size: 14))
                    .lineLimit(1...5).focused($editing).padding(.vertical, 8)
                    .onSubmit { if ready || queue { send() } }
                    .onChange(of: input.text) { _, _ in input.error = nil }
                if count > 200 {
                    Text("\(count)/\(TextDraft.limit)").monospacedDigit().font(.caption)
                        .foregroundStyle(count > TextDraft.limit ? .red : Color.secondary).padding(.bottom, 9)
                }
                Button(action: send) {
                    if input.sending { ProgressView().controlSize(.small).frame(width: 32, height: 32) }
                    else {
                        Image(systemName: queue ? "clock.arrow.circlepath" : "arrow.up.circle.fill").font(.system(size: 30))
                            .foregroundStyle((ready || queue) && input.canSend ? Color.brand : Color.secondary.opacity(0.45))
                    }
                }
                .buttonStyle(.plain).disabled(!(ready || queue) || !input.canSend)
                .accessibilityLabel(queue ? "전송 대기" : "메시지 전송").help(queue ? "연결되면 자동 전송" : "메시지 전송 (Return)")
            }
            .padding(.leading, 15).padding(.trailing, 9).padding(.vertical, 8)
            .background(.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16)
                .stroke(editing ? Color.brand.opacity(0.55) : Color.primary.opacity(0.15)))
        }
        .padding(.horizontal, 18).padding(.top, 7).padding(.bottom, 17)
        .onAppear { editing = true }
        .onChange(of: input.reply?.id) { _, _ in editing = true }
    }
}
