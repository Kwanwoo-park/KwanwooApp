import SwiftUI

struct OfflineButton: View {
    let inbox: Inbox
    @State private var popup = false
    @State private var show = false
    @State private var erase = false

    var body: some View {
        let offline = inbox.offline
        Button("오프라인 보관함", systemImage: offline.store == nil ? "externaldrive" : "externaldrive.fill") {
            popup = true
        }.labelStyle(.iconOnly).buttonStyle(.plain).help("오프라인 보관함")
            .foregroundStyle(offline.problem != nil ? Color.red : .secondary)
            .popover(isPresented: $popup) {
                VStack(alignment: .leading, spacing: 10) {
                    Text("이 Mac에 보관").font(.headline)
                    Text("초안과 첨부 사진, 최근 통화 100건과 열어 본 대화를 암호화해 보관합니다. 로그아웃하면 보관함을 지웁니다.")
                        .font(.callout).fixedSize(horizontal: false, vertical: true)
                    Picker("방별 보관 한도", selection: Binding(get: { offline.limit }, set: { count in
                        offline.setLimit(count)
                        inbox.active?.saveHistory()
                    })) {
                        ForEach([50, 200, 500], id: \.self) { Text("\($0)개").tag($0) }
                    }
                    Text("이전 대화 보기로 불러온 내용까지 저장합니다. 한도를 줄이면 오래된 기록부터 삭제됩니다.")
                        .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    if let problem = offline.problem { Text(problem).foregroundStyle(.red) }
                    if offline.busy { ProgressView().controlSize(.small) }
                    else if offline.store == nil {
                        Button("보관 시작") { Task { await inbox.activateOffline() } }.buttonStyle(.borderedProminent)
                    } else {
                        HStack {
                            Button("오프라인 대화 보기") { popup = false; show = true }
                            Button("보관 중지", role: .destructive) { popup = false; erase = true }
                        }
                    }
                }.padding(16).frame(width: 284)
            }
            .sheet(isPresented: $show) { if let store = offline.store { OfflineReader(store: store) } }
            .alert("이 Mac에 보관한 대화와 초안, 통화 기록을 삭제할까요?", isPresented: $erase) {
                Button("취소", role: .cancel) {}
                Button("삭제하고 중지", role: .destructive) { offline.disable() }
            } message: { Text("서버의 메시지는 유지됩니다.") }
    }
}

struct OfflineReader: View {
    let store: OfflineStore
    @State private var rooms: [LocalHistory] = []
    @State private var selection: String?
    @State private var problem: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack {
            HStack {
                Label("오프라인 대화", systemImage: "externaldrive").font(.headline)
                Spacer()
                Button("닫기") { dismiss() }.keyboardShortcut(.cancelAction)
            }
            Text("저장 시점 이후 수정·삭제한 내용이 반영되지 않을 수 있습니다.")
                .font(.callout).foregroundStyle(.secondary)
            Divider()
            HStack {
                List(rooms, selection: $selection) { room in Text(room.title).lineLimit(2).tag(room.id) }
                    .frame(width: 174)
                if let current = rooms.first(where: { $0.id == selection }) {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 11) {
                            Text("마지막 보관 \(current.updated.formatted())").foregroundStyle(.secondary)
                            ForEach(current.lines) { line in
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(line.name + " · " + line.sent.shortStamp).font(.caption).foregroundStyle(.secondary)
                                    Text(verbatim: line.text).textSelection(.enabled)
                                }
                            }
                        }.padding(10).frame(maxWidth: .infinity, alignment: .leading)
                    }.defaultScrollAnchor(.bottom).id(current.id)
                } else {
                    Text(problem ?? "열어 본 대화가 없습니다.").frame(maxWidth: .infinity)
                }
            }
        }.frame(width: 590, height: 385).padding(20)
        .task {
            do { rooms = try await store.histories(); selection = rooms.first?.id }
            catch { problem = "보관한 대화를 읽을 수 없습니다." }
        }
    }
}
