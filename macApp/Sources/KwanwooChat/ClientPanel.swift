import SwiftUI
import UniformTypeIdentifiers

struct RoomFile: Decodable, Identifiable, Sendable {
    let id, name, kind: String
    let size, offset, expiresAt: Int64
    let ready: Bool
}

extension ChatAPI {
    func sendFile(_ url: URL, room: String, progress: @Sendable (Double) -> Void) async throws {
        let path = "/api/chat/rooms/\(try key(room))/files"
        let input = try FileHandle(forReadingFrom: url)
        defer { try? input.close() }
        let length = try input.seekToEnd()
        guard (1...104_857_600).contains(length) else { throw ChatError.rejected(413, "100MB 이내의 파일을 선택하세요.") }
        struct Start: Encodable { let id, name: String; let size: UInt64 }
        let spec = Start(id: UUID().uuidString.lowercased(), name: url.lastPathComponent, size: length)
        let data = try JSONEncoder().encode(spec)
        var retries = 0
        while true {
            do {
                let reply = try await request(path, method: "POST", json: data)
                var item = try JSONDecoder().decode(RoomFile.self, from: reply.data)
                while !item.ready {
                    guard item.id == spec.id, item.offset >= 0, item.offset < length else { throw ChatError.invalidResponse }
                    try input.seek(toOffset: UInt64(item.offset))
                    guard let bytes = try input.read(upToCount: 1_048_576), !bytes.isEmpty else { throw ChatError.invalidResponse }
                    let chunk = try await request(path + "/" + spec.id, query: ["offset": String(item.offset)],
                                                  method: "PUT", binary: bytes)
                    let next = try JSONDecoder().decode(RoomFile.self, from: chunk.data)
                    guard next.offset == item.offset + Int64(bytes.count) else { throw ChatError.invalidResponse }
                    item = next
                    progress(Double(item.offset) / Double(length))
                    if !item.ready { try await Task.sleep(for: .milliseconds(100)) }
                }
                return
            } catch {
                if case ChatError.rejected(let status, _, _) = error, status < 500 && status != 409 { throw error }
                guard retries < 3 else { throw error }
                retries += 1
                try await Task.sleep(for: .seconds(retries))
            }
        }
    }

    func saveFile(_ item: RoomFile, room: String, url: URL, progress: @Sendable (Double) -> Void) async throws {
        let path = "/api/chat/rooms/\(try key(room))/files/\(try key(item.id))"
        let temp = url.deletingLastPathComponent().appendingPathComponent("." + UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: temp) }
        guard FileManager.default.createFile(atPath: temp.path, contents: nil) else { throw ChatError.invalidResponse }
        let output = try FileHandle(forWritingTo: temp)
        defer { try? output.close() }
        var offset: Int64 = 0
        var attempts = 0
        while offset < item.size {
            do {
                let bytes = try await request(path, query: ["offset": String(offset)]).data
                guard bytes.count == min(1_048_576, item.size - offset) else { throw ChatError.invalidResponse }
                try output.write(contentsOf: bytes)
                offset += Int64(bytes.count)
                progress(Double(offset) / Double(item.size))
                if offset < item.size { try await Task.sleep(for: .milliseconds(100)) }
            } catch let error as URLError {
                guard attempts < 3 else { throw error }
                attempts += 1
                try await Task.sleep(for: .seconds(attempts))
            }
        }
        try output.close()
        if FileManager.default.fileExists(atPath: url.path) { _ = try FileManager.default.replaceItemAt(url, withItemAt: temp) }
        else { try FileManager.default.moveItem(at: temp, to: url) }
    }
}

struct ClientPanel: View {
    let inbox: Inbox
    let chat: Conversation?
    @Environment(\.dismiss) private var dismiss
    @State private var calls = [CloudCall]()
    @State private var joined = [ActiveCall]()
    @State private var files = [RoomFile]()
    @State private var online = [String]()
    @State private var draft = CloudDraft()
    @State private var settings: ChatDevice?
    @State private var note = ""
    @State private var busy = false
    @State private var progress: Double?
    @State private var revoke: ChatDevice?
    @State private var handoff: (call: ActiveCall, listenOnly: Bool)?
    private var client: ChatClient { inbox.client }
    private var api: ChatAPI { inbox.api }

    var body: some View {
        VStack(alignment: .leading) {
            HStack {
                Text(chat?.room.title ?? "채팅 설정").font(.title2.bold()).lineLimit(1)
                Spacer()
                Button("새로고침") { run { try await load() } }.disabled(busy)
                Button("닫기") { dismiss() }.keyboardShortcut(.cancelAction).disabled(busy)
            }
            TabView {
                if let chat { roomTools(chat).tabItem { Text("대화방") } }
                deviceList.tabItem { Text("내 기기") }
                history.tabItem { Text("서버 통화 기록") }
                support.tabItem { Text("업데이트 및 진단") }
            }.disabled(busy)
            if let progress { ProgressView(value: progress).progressViewStyle(.linear) }
            if !note.isEmpty { Text(note).font(.callout).textSelection(.enabled) }
        }.padding(20).frame(width: 570, height: 520)
        .interactiveDismissDisabled(busy)
        .task { do { try await load() } catch { note = errorText(error) } }
        .alert("이 기기에서 로그아웃할까요?", isPresented: Binding(get: { revoke != nil }, set: { if !$0 { revoke = nil } })) {
            if let device = revoke {
                Button("로그아웃", role: .destructive) {
                    run {
                        try await api.request("/api/member/devices/" + api.key(device.id), method: "DELETE")
                        try await load()
                    }
                }
            }
            Button("취소", role: .cancel) {}
        }
    }

    private func requestEntry(_ chat: Conversation, _ entry: ActiveCall, listenOnly: Bool) {
        if entry.takeover {
            handoff = (entry, listenOnly)
            return
        }
        inbox.calls.enter(chat.room, entry, listenOnly: listenOnly)
        dismiss()
    }

    private func roomTools(_ chat: Conversation) -> some View {
        Form {
            Section("온라인 · 공개한 참여자") {
                Text(online.isEmpty ? "현재 표시할 참여자가 없습니다." : online.joined(separator: ", "))
                ForEach(joined) { entry in
                    HStack {
                        Text((entry.video ? "영상 · " : "음성 · ") + entry.joined.joined(separator: ", "))
                        Spacer()
                        Button(entry.takeover ? "듣기만 이어받기" : "듣기만") {
                            requestEntry(chat, entry, listenOnly: true)
                        }.disabled(inbox.calls.session != nil)
                        Button(entry.takeover ? "이 Mac으로 이어받기" : "통화 참여") {
                            requestEntry(chat, entry, listenOnly: false)
                        }.disabled(inbox.calls.session != nil)
                    }
                }
            }
            Section("서버 초안 · 직접 저장한 텍스트만 30일간 보관") {
                Text(draft.content.nonempty ?? "저장된 초안 없음").lineLimit(3)
                HStack {
                    Button("입력창에 불러오기") { chat.input.text = draft.content; dismiss() }.disabled(draft.content.isEmpty)
                    Button("입력 내용 저장") { save(chat.input.text, room: chat.room.id) }.disabled(chat.input.text.isEmpty)
                    Button("삭제") { save("", room: chat.room.id) }.disabled(draft.content.isEmpty)
                }
            }
            Section("파일 · 최대 100MB · 14일 보관") {
                Button("문서, 동영상 또는 오디오 보내기…") { choose(chat.room.id) }
                ForEach(files) { file in
                    HStack {
                        VStack(alignment: .leading) {
                            Text(file.name).lineLimit(1)
                            Text(ByteCountFormatter.string(fromByteCount: file.size, countStyle: .file) + " · " +
                                 date(file.expiresAt) + " 만료").font(.caption)
                        }
                        Spacer()
                        Button("저장…") {
                            let panel = NSSavePanel()
                            panel.nameFieldStringValue = (file.name as NSString).lastPathComponent
                            guard panel.runModal() == .OK, let url = panel.url else { return }
                            run {
                                progress = 0
                                try await api.saveFile(file, room: chat.room.id, url: url) { value in
                                    Task { @MainActor in progress = value }
                                }
                                note = "저장했습니다."
                            }
                        }
                    }
                }
            }
        }.formStyle(.grouped)
        .alert("이 Mac으로 통화를 이어받을까요?",
               isPresented: Binding(get: { handoff != nil }, set: { if !$0 { handoff = nil } }),
               presenting: handoff) { choice in
            Button("취소", role: .cancel) {}
            Button(choice.listenOnly ? "듣기만 이어받기" : "이어받기") {
                inbox.calls.enter(chat.room, choice.call, listenOnly: choice.listenOnly)
                dismiss()
            }.disabled(inbox.calls.session != nil)
        } message: { _ in
            Text("다른 기기에서 진행 중인 통화가 종료됩니다.")
        }
    }

    private var deviceList: some View {
        Form {
            if let value = Binding($settings) {
                Section("이 Mac") {
                    TextField("기기 이름", text: value.label)
                    Toggle("메시지 알림", isOn: value.messages)
                    Toggle("전화 수신 알림", isOn: value.calls)
                    Toggle("같은 방 참여자에게 온라인 상태 공개", isOn: value.online)
                    Button("설정 저장") { run { try await client.register(inbox, setting: settings); note = "설정을 저장했습니다." } }
                }
            }
            Section("연결한 기기") {
                ForEach(client.devices) { device in
                    HStack {
                        Text(device.label + " · " + device.platform + " " + device.version)
                        Spacer()
                        if !device.current { Button("로그아웃") { revoke = device } }
                    }
                }
            }
        }.formStyle(.grouped)
    }
    private var history: some View {
        List {
            if calls.isEmpty { Text("통화 기록이 없습니다.") }
            ForEach(calls) { call in
                let room = inbox.rooms.first(where: { $0.id == call.roomId })
                HStack {
                    Image(systemName: call.video ? "video" : "phone")
                    VStack(alignment: .leading) {
                        Text((room?.title ?? "이전 대화방") + " · " + (call.outgoing ? "발신" : "수신") + " · " + call.title)
                            .foregroundStyle(call.outcome == "MISSED" ? Color.red : .primary)
                        Text(date(call.startedAt) + " · 복구 \(call.recoveries)회 · 이어받기 \(call.transfers)회").font(.caption)
                        if let rtt = call.rttMs, let loss = call.lossPercent {
                            Text("왕복 \(rtt)ms · 손실 \(loss, specifier: "%.1f")%").font(.caption)
                        }
                        if let start = call.answeredAt, let end = call.endedAt { Text("\((end-start)/1000)초").font(.caption) }
                    }
                    Spacer()
                    if let room { Button("방 열기") { inbox.select(room); dismiss() } }
                }
            }
        }
    }

    private var support: some View {
        Form {
            Text("Kwanwoo Chat " + ChatClient.version + " · " + inbox.connectionStatus)
            if let release = client.release {
                Text(release.notice.nonempty ?? "등록된 업데이트가 없습니다.")
                if !release.notes.isEmpty { Text(release.notes) }
                if let url = URL(string: release.url), url.scheme == "https" { Link("업데이트 열기", destination: url) }
            }
            Section("오류 유형과 앱 버전만 전송합니다.") {
                ForEach(["SYNC", "CALL", "UPLOAD", "NOTIFICATION", "LOGIN"], id: \.self) { key in
                    Button(["SYNC":"동기화", "CALL":"통화", "UPLOAD":"파일", "NOTIFICATION":"알림", "LOGIN":"로그인"][key]! + " 오류 보고") {
                        run {
                            try await api.request("/api/chat/client/issue", body: ["category": key, "version": ChatClient.version])
                            note = "오류를 보고했습니다."
                        }
                    }
                }
            }
        }.formStyle(.grouped)
    }

    private func date(_ time: Int64) -> String {
        Date(timeIntervalSince1970: Double(time)/1000).formatted(date: .abbreviated, time: .shortened)
    }

    private func load() async throws {
        try await client.register(inbox)
        settings = client.current
        if let room = chat?.room.id, RoomInvite.valid(room) {
            let prefix = "/api/chat/rooms/" + room
            joined = try await api.call(prefix + "/active-call")
            draft = try await api.call(prefix + "/draft")
            online = try await api.call(prefix + "/online")
            files = try await api.call(prefix + "/files")
        }
        calls = try await api.call("/api/chat/client/calls")
        client.release = try await api.call("/api/chat/client/release")
    }

    private func run(_ action: @escaping @MainActor () async throws -> Void) {
        busy = true
        note = ""
        Task {
            defer { busy = false; progress = nil }
            do { try await action() }
            catch ChatError.rejected(409, _, _) { note = "다른 기기에서 변경했습니다. 새로고침 후 확인해 주세요." }
            catch { note = errorText(error) }
        }
    }

    private func save(_ text: String, room: String) {
        run {
            let payload = CloudDraft(content: text, revision: draft.revision)
            let result = try await api.request("/api/chat/rooms/\(api.key(room))/draft", method: "PUT",
                                               json: JSONEncoder().encode(payload))
            draft = try JSONDecoder().decode(CloudDraft.self, from: result.data)
            note = "초안을 반영했습니다."
        }
    }

    private func choose(_ room: String) {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = ["pdf","txt","zip","docx","xlsx","pptx","mp4","mov","mp3","wav","m4a","aac"].compactMap { UTType(filenameExtension: $0) }
        guard panel.runModal() == .OK, let url = panel.url else { return }
        run {
            progress = 0
            try await api.sendFile(url, room: room) { value in Task { @MainActor in progress = value } }
            try await load()
            note = "전송했습니다."
        }
    }
}
