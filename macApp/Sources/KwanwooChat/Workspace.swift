import SwiftUI

struct Workspace: View {
    let inbox: Inbox
    let logout: () -> Void
    @Environment(\.scenePhase) private var phase
    @State private var search = ""
    @State private var creating = false
    @State private var devices = false
    @State private var showHistory = false
    @State private var showTodos = false
    @State private var showSaved = false
    @State private var showAgenda = false
    @State private var showSearch = false
    @State private var archived = false
    @State private var confirmLogout = false
    @State private var settings: Room?
    private let alerts = MacAlerts.shared
    @State private var profile: Member?

    var body: some View {
        VStack(spacing: 0) {
            CallBanner(inbox: inbox)
            workspace
                .disabled(inbox.calls.session?.compact == false)
                .accessibilityHidden(inbox.calls.session?.compact == false)
        }
        .overlay {
            if let call = inbox.calls.session, !call.compact {
                CallView(calls: inbox.calls, call: call).id(call.start.callId)
            }
        }
        .task { await inbox.calls.monitor() }
        .task(id: inbox.calls.incoming?.callId) { await alerts.updateCall(inbox.calls.incoming) }
        .onChange(of: inbox.calls.expired) { _, expired in if expired { inbox.expired = true } }
        .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.willSleepNotification)) { _ in
            inbox.calls.shutdown()
        }
        .onReceive(DistributedNotificationCenter.default().publisher(for: .init("com.apple.screenIsLocked"))) { _ in
            inbox.calls.privacy(true)
        }
        .onReceive(DistributedNotificationCenter.default().publisher(for: .init("com.apple.screenIsUnlocked"))) { _ in
            inbox.calls.privacy(false)
        }
        .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.sessionDidResignActiveNotification)) { _ in
            inbox.calls.privacy(true)
        }
        .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.sessionDidBecomeActiveNotification)) { _ in
            inbox.calls.privacy(false)
        }
        .onDisappear { inbox.calls.shutdown() }
    }

    private var workspace: some View {
        HStack(spacing: 0) {
            sidebar.frame(width: 280).background(.thinMaterial)
            Divider()
            Group {
                if let conversation = inbox.active {
                    ChatView(inbox: inbox, conversation: conversation)
                        .id(conversation.subscription)
                } else {
                    VStack(spacing: 14) {
                        Image(systemName: "bubble.left.and.bubble.right")
                            .font(.system(size: 44, weight: .light)).foregroundStyle(Color.brand)
                        Text(inbox.rooms.isEmpty ? "대화를 시작해 보세요" : "채팅방을 선택하세요")
                            .font(.title3.bold())
                        Button("새 대화", systemImage: "square.and.pencil") { creating = true }
                            .buttonStyle(.borderedProminent).controlSize(.large)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.surface)
        }
        .sheet(isPresented: $creating) { NewChatView(inbox: inbox) }
        .sheet(item: $profile) { ProfileView(inbox: inbox, member: $0) }
        .onChange(of: inbox.active?.room.id) { _, _ in search = "" }
        .sheet(isPresented: $showSaved) { MessageBrowser(inbox: inbox, mode: .saved) }
        .sheet(isPresented: $showHistory) { CallHistory(inbox: inbox) }
        .sheet(isPresented: $showTodos) { PersonalTodos(inbox: inbox) }
        .sheet(isPresented: $showAgenda) { ScheduleView(inbox: inbox) }
        .sheet(isPresented: $showSearch) { MessageBrowser(inbox: inbox, mode: .global) }
        .sheet(item: $settings) { room in RoomSettingsView(inbox: inbox, room: room) }
        .task(id: phase) {
            guard phase == .active else { return }
            while !Task.isCancelled {
                do {
                    try await synchronizeSettings()
                } catch ChatError.expired { inbox.expired = true; return }
                catch { /* Room management retries on demand. */ }
                do { try await Task.sleep(for: .seconds(45)) } catch { return }
            }
        }
        .onAppear { alerts.start(inbox) }
        .onDisappear { alerts.stop(inbox) }
        .onReceive(NotificationCenter.default.publisher(for: NSWindow.didMiniaturizeNotification)) { _ in
            inbox.minimized = true
        }
        .onReceive(NotificationCenter.default.publisher(for: NSWindow.didDeminiaturizeNotification)) { _ in
            inbox.minimized = false
        }
        .task(id: phase) {
            guard phase == .active else { return }
            while !Task.isCancelled {
                if !inbox.loading && !creating { await inbox.refresh() }
                do { try await Task.sleep(for: .seconds(30)) } catch { return }
            }
        }
        .task {
            if await inbox.client.bootstrap() { try? await inbox.client.register(inbox) }
            await inbox.listen()
        }
        .task { await inbox.client.monitor(inbox) }
        .task { await inbox.client.processOutbox(inbox) }
        .sheet(isPresented: $devices) { ClientPanel(inbox: inbox, chat: inbox.active) }
        .onChange(of: inbox.rooms.reduce(0) { $0 + ($1.unreadCount ?? 0) }, initial: true) { _, count in
            NSApp.dockTile.badgeLabel = count > 0 ? String(count) : nil
        }
        .onDisappear { NSApp.dockTile.badgeLabel = nil }
    }

    private var filtered: [Room] {
        let term = search.trimmed
        let rooms = inbox.planner.list(inbox.rooms, archived: archived)
        return term.isEmpty ? rooms : rooms.filter { $0.title.localizedCaseInsensitiveContains(term) }
    }

    private func synchronizeSettings() async throws {
        try await inbox.planner.refresh()
        try await inbox.planner.previewSetting()
    }

    private func place(_ room: Room, _ position: Placement) {
        Task {
            do { try await inbox.planner.place(room.id, placement: position) }
            catch ChatError.expired { inbox.expired = true }
            catch { inbox.listError = errorText(error) }
        }
    }

    private var sidebar: some View {
        VStack(spacing: 0) {
            HStack(spacing: 13) {
                Text(archived ? "보관함" : "대화").font(.system(size: 22, weight: .bold))
                Spacer()
                if inbox.loading { ProgressView().controlSize(.small) }
                Button("전체 대화 검색", systemImage: "text.magnifyingglass") { showSearch = true }
                    .help("전체 대화 검색 (⇧⌘F)").keyboardShortcut("f", modifiers: [.command, .shift])
                Button("저장한 메시지", systemImage: "bookmark") { showSaved = true }
                    .help("저장한 메시지 (⇧⌘S)").keyboardShortcut("s", modifiers: [.command, .shift])
                Button("새로고침", systemImage: "arrow.clockwise") {
                    Task {
                        await inbox.refresh()
                        do { try await synchronizeSettings() }
                        catch ChatError.expired { inbox.expired = true }
                        catch { inbox.listError = errorText(error) }
                    }
                }
                    .help("채팅방 새로고침").keyboardShortcut("r").disabled(inbox.loading)
                Button("새 대화", systemImage: "square.and.pencil") { creating = true }
                    .help("새 대화").keyboardShortcut("n")
            }
            .font(.system(size: 16, weight: .medium)).buttonStyle(.plain).labelStyle(.iconOnly)
            .padding(.horizontal, 20).padding(.top, 21).padding(.bottom, 15)
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                TextField("채팅방 검색", text: $search).textFieldStyle(.plain)
                if !search.isEmpty {
                    Button("검색어 지우기", systemImage: "xmark.circle.fill") { search = "" }
                        .labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, 10).frame(height: 33)
            .background(.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 9))
            .padding(.horizontal, 16).padding(.bottom, 12)
            HStack {
                Button(archived ? "대화 목록" : "보관함", systemImage: archived ? "chevron.left" : "archivebox") {
                    archived.toggle()
                }
                Spacer()
                Button("기기 및 동기화", systemImage: "laptopcomputer.and.iphone") { devices = true }
                    .labelStyle(.iconOnly).help("기기 설정 · 서버 통화 기록 · 파일")
                Button("통화 기록", systemImage: inbox.calls.unseen > 0 ? "phone.badge.waveform.fill" : "phone") {
                    showHistory = true
                }.foregroundStyle(inbox.calls.unseen > 0 ? Color.red : Color.secondary)
                Menu {
                    Button("내 할 일", systemImage: "checklist") { showTodos = true }
                    Button("방해금지 · 예약", systemImage: "clock") { showAgenda = true }
                } label: { Label("일정", systemImage: "calendar") }
                    .menuStyle(.borderlessButton).fixedSize()
            }.buttonStyle(.plain).font(.callout).foregroundStyle(.secondary)
                .padding(.horizontal, 19).padding(.bottom, 12)
            if let notice = inbox.client.release?.notice.nonempty ?? inbox.client.diagnostic {
                Button(notice) { devices = true }.font(.caption).padding(6)
            }
            if let error = inbox.listError {
                Text(error).font(.callout).foregroundStyle(.red).padding()
            }
            ScrollView {
                LazyVStack(spacing: 3) {
                    if filtered.isEmpty && !inbox.loading && inbox.listError == nil {
                        Text(!search.trimmed.isEmpty ? "검색 결과가 없습니다." : archived ? "보관한 방이 없습니다." : "표시할 채팅방이 없습니다.")
                            .foregroundStyle(.secondary).padding(.vertical, 24)
                    }
                    ForEach(filtered) { room in
                        let placement = inbox.planner.row(room.id).placement
                        Button { inbox.select(room) } label: {
                            RoomRow(room: room, selected: inbox.active?.room.id == room.id, pinned: placement == .pinned)
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            Button(placement == .pinned ? "상단 고정 해제" : "상단 고정", systemImage: "pin") {
                                place(room, placement == .pinned ? .standard : .pinned)
                            }
                            Button(archived ? "보관 해제" : "보관", systemImage: "archivebox") {
                                place(room, archived ? .standard : .archived)
                            }
                            Button("방 설정과 공지", systemImage: "slider.horizontal.3") { settings = room }
                        }
                    }
                }.padding(.horizontal, 9)
            }
            Divider()
            HStack(spacing: 10) {
                Button { profile = inbox.api.member } label: {
                    HStack(spacing: 10) {
                        Avatar(title: inbox.api.member.displayName, size: 32, path: inbox.api.member.profile)
                        Text(inbox.api.member.displayName).font(.headline).lineLimit(1)
                    }
                }.buttonStyle(.plain).help("내 프로필")
                Spacer()
                OfflineButton(inbox: inbox)
                AlertPreferences(alerts: alerts, calls: inbox.calls)
                Button("로그아웃", systemImage: "rectangle.portrait.and.arrow.right") {
                    if inbox.offline.store != nil { confirmLogout = true }
                    else { logout() }
                }
                    .disabled(inbox.offline.busy)
                    .alert("로그아웃할까요?", isPresented: $confirmLogout) {
                        Button("취소", role: .cancel) {}
                        Button("로그아웃", role: .destructive, action: logout)
                    } message: {
                        Text("이 Mac에 저장된 대화와 초안, 첨부 사진과 통화 기록을 삭제합니다. 서버의 대화는 유지됩니다.")
                    }
                    .buttonStyle(.plain).labelStyle(.iconOnly).help("로그아웃")
                    .foregroundStyle(.secondary).font(.system(size: 16))
            }.padding(16)
        }
    }
}

struct Avatar: View {
    let title: String
    var group = false
    var size: CGFloat = 39
    var path: String?
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let palette: [Color] = [.indigo, .teal, .blue, .purple, .orange, .pink]
        let color = palette[title.utf8.reduce(0) { ($0 + Int($1)) % palette.count }]
        ZStack {
            Circle().fill(color.opacity(0.14))
            if group {
                Image(systemName: "person.2.fill")
            } else {
                Text(String(title.prefix(1)).uppercased())
            }
        }
        .font(.system(size: size * 0.4, weight: .semibold))
        .foregroundStyle(color).brightness(scheme == .light ? -0.10 : 0.10)
        .frame(width: size, height: size)
        .overlay {
            if !group, let source = path?.nonempty {
                Thumbnail(path: source, side: size, avatar: true).clipShape(Circle())
            }
        }
        .accessibilityHidden(true)
    }
}

private struct RoomRow: View {
    let room: Room
    let selected: Bool
    let pinned: Bool
    @State private var hovering = false

    var body: some View {
        HStack(spacing: 10) {
            Avatar(title: room.title, group: room.isGroup, path: room.participants?.first?.profile)
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    if pinned { Image(systemName: "pin.fill").font(.caption2).foregroundStyle(Color.brand) }
                    Text(room.title).font(.system(size: 14, weight: .semibold))
                    Spacer(minLength: 0)
                    Text(room.lastChatTime?.chatTime ?? "").font(.caption).foregroundStyle(.secondary)
                        .monospacedDigit().fixedSize()
                }
                HStack(spacing: 4) {
                    Text(room.lastMessage?.nonempty ?? "새 대화").foregroundStyle(.secondary)
                    Spacer(minLength: 0)
                    if let unread = room.unreadCount, unread > 0 {
                        Text(unread > 99 ? "99+" : String(unread)).font(.caption.bold())
                            .foregroundStyle(.white).padding(.horizontal, 5).frame(minWidth: 17, minHeight: 17)
                            .background(Color.brand, in: Capsule()).fixedSize()
                    }
                }
            }
        }
        .lineLimit(1).padding(.horizontal, 11).frame(height: 67)
        .background(selected ? Color.brand.opacity(0.15) : Color.primary.opacity(hovering ? 0.05 : 0),
                    in: RoundedRectangle(cornerRadius: 11))
        .contentShape(Rectangle())
        .onHover { hovering = $0 }
    }
}
