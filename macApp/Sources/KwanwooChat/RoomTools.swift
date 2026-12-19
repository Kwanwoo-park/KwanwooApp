import SwiftUI

enum RoomTool: String, CaseIterable, Identifiable {
    case settings = "방 설정과 공지", schedule = "예약 메시지", poll = "일정 투표"
    case meetings = "모임과 회의록", tasks = "그룹 할 일", resources = "링크 자료함", boards = "게시글 공유"
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .settings: "slider.horizontal.3"
        case .schedule: "clock"
        case .poll: "chart.bar"
        case .meetings: "calendar"
        case .tasks: "checklist"
        case .resources: "link"
        case .boards: "doc.richtext"
        }
    }
}

@MainActor @Observable
final class WorkState {
    var busy = false
    var problem: String?
    var status: String?
    func perform(_ inbox: Inbox, success: String? = nil, _ action: @MainActor () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        problem = nil
        status = nil
        defer { busy = false }
        do {
            try await action()
            status = success
        } catch {
            if case ChatError.expired = error { inbox.expired = true }
            if !Task.isCancelled { problem = errorText(error) }
        }
    }
    func run(_ inbox: Inbox, success: String? = nil, _ action: @escaping @MainActor () async throws -> Void) {
        Task { await perform(inbox, success: success, action) }
    }
}

struct ToolSheet<Content: View>: View {
    let title: String
    let work: WorkState
    var reload: (() -> Void)?
    @ViewBuilder let content: () -> Content
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 14) {
                Text(title).font(.title2.bold()).lineLimit(1)
                Spacer()
                if work.busy { ProgressView().controlSize(.small) }
                if let reload {
                    Button("새로고침", systemImage: "arrow.clockwise", action: reload).help("새로고침")
                }
                Button("닫기", systemImage: "xmark") { dismiss() }.keyboardShortcut(.cancelAction)
            }.buttonStyle(.plain).labelStyle(.iconOnly).disabled(work.busy)
            if let error = work.problem {
                Text(error).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true)
            } else if let status = work.status {
                Label(status, systemImage: "checkmark.circle.fill").foregroundStyle(.green)
            }
            Divider()
            ScrollView {
                VStack(alignment: .leading, spacing: 14) { content() }
                    .padding(.horizontal, 4).padding(.vertical, 3)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }.disabled(work.busy)
        }.padding(21).frame(width: 532, height: 426).interactiveDismissDisabled(work.busy)
            .environment(\.locale, Locale(identifier: "ko_KR"))
    }
}

struct RoomTools: View {
    let inbox: Inbox
    let conversation: Conversation
    let tool: RoomTool
    var body: some View {
        let room = conversation.room
        switch tool {
        case .settings: RoomSettingsView(inbox: inbox, room: room)
        case .schedule: ScheduleView(inbox: inbox, room: room)
        case .poll: PollsView(inbox: inbox, conversation: conversation)
        case .tasks, .meetings: TeamView(inbox: inbox, room: room, meetings: tool == .meetings)
        case .resources: ResourceView(inbox: inbox, room: room)
        case .boards: BoardsView(inbox: inbox, destination: room)
        }
    }
}

struct RoomSettingsView: View {
    let inbox: Inbox
    let room: Room
    @State private var work = WorkState()
    @State private var muted = false
    @State private var info: RoomInfo?
    @State private var plan: RoomPlan?
    @State private var announcement = ""
    @State private var noticeID = ""
    @State private var host: Int?
    @State private var deputy: Int?
    @State private var transfer = false
    private var planner: Planner { inbox.planner }
    private var entry: RoomSettings { planner.row(room.id) }

    var body: some View {
        ToolSheet(title: room.title + " · 방 설정", work: work, reload: { Task { await load() } }) {
            Picker("목록 위치", selection: Binding(get: { entry.placement }, set: { choice in
                work.run(inbox) { try await planner.place(room.id, placement: choice) }
            })) {
                ForEach(Placement.allCases, id: \.self) { Text($0.title).tag($0) }
            }.pickerStyle(.segmented)
            Toggle("이 방의 알림 음소거", isOn: Binding(get: { muted }, set: { value in
                work.run(inbox) { muted = try await planner.mute(room.id, value: value) }
            }))
            Toggle("방해금지 시간에도 이 방 알림 받기", isOn: Binding(get: { entry.bypassQuiet }, set: { value in
                work.run(inbox) { try await planner.place(room.id, bypass: value) }
            })).disabled(muted)
            if let plan {
                Divider()
                Text("메시지 공지").font(.headline)
                if let current = entry.notice { Text(current).foregroundStyle(.secondary) }
                HStack {
                    Picker("메시지", selection: $noticeID) {
                        Text("공지로 표시할 메시지 선택").tag("")
                        ForEach(plan.messages) { Text(String($0.text.prefix(42))).tag($0.id) }
                    }.labelsHidden()
                    Button("지정") { setNotice(noticeID) }.disabled(noticeID.isEmpty)
                    if entry.noticeId != nil { Button("해제") { setNotice(nil) } }
                }
            }
            if let info {
                if info.host == true {
                    Divider()
                    Text("채팅방 공지").font(.headline)
                    TextField("공지 내용을 입력하세요. 비우면 공지가 사라집니다.", text: $announcement, axis: .vertical)
                        .lineLimit(2...6)
                    HStack {
                        Text("\(announcement.utf16.count)/500").foregroundStyle(.secondary)
                        Spacer()
                        Button("공지 저장") {
                            work.run(inbox, success: "공지를 저장했습니다.") {
                                try await inbox.api.announcement(room.id, body: announcement)
                                self.info = try await inbox.api.info(room.id)
                            }
                        }.disabled(announcement.utf16.count > 500 || announcement == (info.announcement ?? ""))
                    }
                }
                if info.canDelegate == true {
                    Divider()
                    Text("권한 관리").font(.headline)
                    HStack {
                        peoplePicker(info, hostRole: false)
                        Button("부방장 변경") { delegate("DEPUTY", deputy) }.disabled(info.deputyId == deputy)
                    }
                    HStack {
                        peoplePicker(info, hostRole: true)
                        Button("방장 위임") { transfer = true }.disabled(host == nil || info.hostId == host)
                    }
                }
            }
        }
        .task { await load() }
        .alert("방장을 위임할까요?", isPresented: $transfer) {
            Button("취소", role: .cancel) {}
            Button("위임", role: .destructive) { delegate("HOST", host) }
        } message: {
            Text("\(info?.members.first { $0.id == host }?.name ?? "선택한 회원")님에게 관리 권한이 넘어갑니다.")
        }
    }

    private func peoplePicker(_ info: RoomInfo, hostRole: Bool) -> some View {
        Picker(hostRole ? "방장" : "부방장", selection: hostRole ? $host : $deputy) {
            Text(hostRole ? "선택" : "없음").tag(nil as Int?)
            ForEach(info.members.filter { hostRole || $0.id != info.hostId }) { person in
                Text(person.name).tag(Optional(person.id))
            }
        }
    }

    private func setNotice(_ message: String?) {
        work.run(inbox, success: "메시지 공지를 변경했습니다.") {
            try await inbox.api.notice(room.id, message: message)
            noticeID = ""
            try await planner.refresh()
        }
    }

    private func delegate(_ role: String, _ id: Int?) {
        work.run(inbox, success: "역할을 변경했습니다.") {
            try await inbox.api.delegate(room.id, role: role, member: id)
            try await loadInfo()
        }
    }

    private func loadInfo() async throws {
        let detail = try await inbox.api.info(room.id)
        info = detail
        announcement = detail.announcement ?? ""
        host = detail.hostId
        deputy = detail.deputyId
    }

    private func load() async {
        await work.perform(inbox) {
            try await planner.refresh()
            muted = try await planner.mute(room.id)
            try await loadInfo()
            plan = try await inbox.api.plan(room.id)
        }
    }
}

struct ScheduleView: View {
    let inbox: Inbox
    var room: Room?
    @State private var work = WorkState()
    @State private var bodyText = ""
    @State private var at = Date().addingTimeInterval(3600)
    @State private var start = KoreaTime.date("22:00")!
    @State private var end = KoreaTime.date("08:00")!
    @State private var quiet = false
    @State private var cancel: ScheduleEntry?

    var body: some View {
        ToolSheet(title: room == nil ? "방해금지와 예약 관리" : "예약 메시지 · \(room!.title)",
                  work: work, reload: { Task { await refresh() } }) {
            if let room {
                TextField("예약할 메시지", text: $bodyText, axis: .vertical).lineLimit(3...5)
                DatePicker("발송 시각 (한국)", selection: $at, in: Date()...)
                    .environment(\.timeZone, KoreaTime.zone)
                HStack {
                    Text("1년 이내 · \(bodyText.trimmed.utf16.count)/255자").foregroundStyle(.secondary)
                    Spacer()
                    Button("예약 전송 등록") {
                        work.run(inbox, success: "예약을 등록했습니다.") {
                            try await inbox.api.schedule(room.id, text: bodyText, at: at)
                            bodyText = ""
                            try await inbox.planner.refresh()
                        }
                    }.buttonStyle(.borderedProminent).disabled(!(1...255).contains(bodyText.trimmed.utf16.count))
                }
            } else {
                Toggle("방해금지 사용 (한국 시각)", isOn: $quiet)
                HStack {
                    DatePicker("시작", selection: $start, displayedComponents: .hourAndMinute)
                    DatePicker("종료", selection: $end, displayedComponents: .hourAndMinute)
                    Spacer()
                    Button("저장") {
                        work.run(inbox, success: "방해금지 시간을 저장했습니다.") {
                            let hours = quiet ? QuietHours(start: KoreaTime.stamp(start, timeOnly: true),
                                                          end: KoreaTime.stamp(end, timeOnly: true)) : QuietHours()
                            try await inbox.api.quiet(hours)
                            try await inbox.planner.refresh()
                        }
                    }
                }.environment(\.timeZone, KoreaTime.zone)
                Text("알림 예외는 각 채팅방 설정에서, 새 예약은 채팅방의 예약 메시지에서 등록합니다.")
                    .font(.callout).foregroundStyle(.secondary)
            }
            Divider()
            let list = inbox.planner.agenda?.pending.filter { room == nil || $0.roomId == room?.id } ?? []
            Text("예약 목록 \(list.count)").font(.headline)
            ForEach(list) { item in
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text((inbox.rooms.first { $0.id == item.roomId }?.title ?? "채팅방") + " · " + item.at.shortStamp)
                            .font(.caption).foregroundStyle(.secondary)
                        Text(verbatim: item.body)
                        if item.failed { Text("발송 실패").foregroundStyle(.red) }
                    }
                    Spacer()
                    Button("예약 취소") { cancel = item }
                }
            }
        }
        .task { await refresh() }
        .alert("예약 메시지를 취소할까요?", isPresented: Binding(get: { cancel != nil }, set: { if !$0 { cancel = nil } }),
               presenting: cancel) { item in
            Button("유지", role: .cancel) {}
            Button("예약 취소", role: .destructive) {
                work.run(inbox, success: "예약을 취소했습니다.") {
                    try await inbox.api.cancelSchedule(item.id)
                    try await inbox.planner.refresh()
                }
            }
        } message: { Text(verbatim: $0.body) }
    }

    private func refresh() async {
        await work.perform(inbox) {
            try await inbox.planner.refresh()
            if let hours = inbox.planner.agenda?.quiet {
                quiet = hours.start != nil
                if let s = hours.start.flatMap(KoreaTime.date), let e = hours.end.flatMap(KoreaTime.date) {
                    start = s
                    end = e
                }
            }
        }
    }
}
