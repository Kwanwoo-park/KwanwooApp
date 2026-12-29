import SwiftUI

struct CallRecord: Identifiable, Codable, Sendable {
    enum Outcome: String, Codable {
        case missed = "부재중", declined = "거절", outgoing = "발신", incoming = "수신", failed = "연결 실패"
    }
    let id, room, name: String
    let video: Bool
    let date: Date
    let outcome: Outcome
    let duration: String?

    init(_ call: CallSignal, _ title: String, _ outcome: Outcome, duration: String? = nil) {
        id = call.callId
        room = call.roomId
        name = title
        video = call.video == true
        self.outcome = outcome
        self.duration = duration
        date = Date()
    }
}

struct CallHistory: View {
    let inbox: Inbox
    @Environment(\.dismiss) private var dismiss
    @State private var missedOnly = false
    @State private var clear = false
    private var calls: CallCenter { inbox.calls }

    var body: some View {
        VStack(spacing: 14) {
            HStack {
                Text("최근 통화").font(.title2.bold())
                Spacer()
                Picker("목록", selection: $missedOnly) {
                    Text("전체").tag(false)
                    Text("부재중").tag(true)
                }.labelsHidden().pickerStyle(.segmented).frame(width: 155)
            }
            let records = calls.history.filter { !missedOnly || $0.outcome == .missed }
            if records.isEmpty {
                ContentUnavailableView("통화 내역이 없습니다", systemImage: "phone")
            } else {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(records) { record in
                            row(record)
                            Divider()
                        }
                    }.padding(.horizontal, 12)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 14))
            }
            HStack {
                Button("기록 지우기", role: .destructive) { clear = true }.disabled(calls.history.isEmpty)
                    .confirmationDialog("이 Mac의 통화 기록을 모두 지울까요?", isPresented: $clear) {
                        Button("모두 지우기", role: .destructive) { calls.clearHistory() }
                    }
                Text(inbox.offline.store == nil ? "현재 로그인 중의 기록" : "이 Mac에 암호화해 보관").font(.caption).foregroundStyle(.secondary)
                Spacer()
                Button("닫기") { dismiss() }.keyboardShortcut(.cancelAction)
            }
        }.padding(20).frame(width: 540, height: 460).background(Color.surface)
            .onAppear { calls.unseen = 0 }
            .onChange(of: calls.incoming?.callId) { _, id in if id != nil { dismiss() } }
    }

    private func row(_ record: CallRecord) -> some View {
        HStack(spacing: 12) {
            Image(systemName: record.video ? "video.fill" : "phone.fill")
                .foregroundStyle(record.outcome == .missed ? Color.red : Color.brand)
            VStack(alignment: .leading, spacing: 3) {
                Text(record.name).font(.headline).lineLimit(1)
                Text([record.outcome.rawValue, record.duration].compactMap { $0 }.joined(separator: " · "))
                    .foregroundStyle(.secondary).font(.callout)
            }
            Spacer()
            Text(record.date.formatted(.dateTime.month().day().hour().minute().locale(Locale(identifier: "ko_KR")))).foregroundStyle(.secondary)
            if let room = inbox.rooms.first(where: { $0.id == record.room }) {
                Button(room.isGroup ? "그룹에 걸기" : "다시 걸기") {
                    dismiss()
                    calls.dial(room, video: record.video)
                }.disabled(calls.session != nil || calls.incoming != nil)
            }
        }.padding(.vertical, 13)
    }
}

// A separate, non-activating panel keeps the SwiftUI call alive across Spaces.
@MainActor final class FloatingCall {
    private var window: NSPanel?
    func show(_ call: CallSession) {
        if let window { window.orderFrontRegardless(); return }
        let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 330, height: 227),
                            styleMask: [.nonactivatingPanel, .resizable, .borderless], backing: .buffered, defer: false)
        panel.minSize = NSSize(width: 280, height: 168)
        panel.isFloatingPanel = true
        panel.level = .floating
        panel.isMovableByWindowBackground = true
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        panel.isReleasedWhenClosed = false
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.contentView = NSHostingView(rootView: MiniCall(call: call))
        if let bounds = NSScreen.main?.visibleFrame {
            panel.setFrameOrigin(NSPoint(x: bounds.maxX - 350, y: bounds.maxY - 249))
        }
        window = panel
        panel.orderFrontRegardless()
    }

    func hide() {
        window?.orderOut(nil)
        window?.contentView = nil
        window?.close()
        window = nil
    }
}

private struct MiniCall: View {
    let call: CallSession
    var body: some View {
        VStack(spacing: 0) {
            let peer = call.peers.values.filter(\.active).sorted { $0.id < $1.id }.first
            ZStack {
                if let peer, let track = call.videos[peer.id] {
                    VideoSurface(track: track)
                } else {
                    Image(systemName: "waveform").font(.largeTitle)
                }
            }.frame(maxWidth: .infinity, maxHeight: .infinity)
            HStack {
                Text(call.status).monospacedDigit().lineLimit(1)
                Spacer()
                if call.listenOnly {
                    Label("듣기만", systemImage: "headphones")
                } else {
                    Button("음소거", systemImage: call.micOn ? "mic.fill" : "mic.slash.fill") { call.toggleMic() }
                }
                if call.sharing {
                    Button("공유 중지", systemImage: "rectangle.on.rectangle.slash") { call.toggleShare() }
                }
                Button("통화 보기", systemImage: "pip.exit") {
                    call.hidePanel()
                    call.compact = false
                    NSApp.activate(ignoringOtherApps: true)
                    NSApp.windows.first(where: { !($0 is NSPanel) && $0.canBecomeMain })?.makeKeyAndOrderFront(nil)
                }
                Button("통화 종료", systemImage: "phone.down.fill") { call.finish() }
                    .buttonStyle(.borderedProminent).tint(.red)
            }.labelStyle(.iconOnly).padding(10)
        }.foregroundStyle(.white).background(Color(red: 0.08, green: 0.12, blue: 0.19))
            .clipShape(RoundedRectangle(cornerRadius: 14)).environment(\.colorScheme, .dark)
    }
}
