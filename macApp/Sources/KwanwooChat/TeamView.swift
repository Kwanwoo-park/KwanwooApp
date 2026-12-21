import SwiftUI

private struct Assignment: Identifiable {
    let id = UUID()
    var task: TeamTask?
    var meeting: Int?
    var text = ""
}

private let states = ["OPEN": "대기", "DOING": "진행 중", "DONE": "완료"]
private let answers = ["YES": "참석", "NO": "불참", "MAYBE": "미정"]

struct TeamView: View {
    let inbox: Inbox
    let room: Room
    let meetings: Bool
    @State private var work = WorkState()
    @State private var info: RoomInfo?
    @State private var list: [Meeting] = []
    @State private var page = 0
    @State private var more = false
    @State private var assignment: Assignment?
    @State private var editing: Meeting?
    @State private var removing: TeamTask?
    @State private var repeating: Meeting?
    @State private var weeks = 1
    @State private var filter = "ALL"

    var body: some View {
        ToolSheet(title: (meetings ? "모임과 회의록" : "그룹 할 일") + " · " + room.title,
                  work: work, reload: refresh) {
            if meetings { meetingList }
            else { taskList }
        }
        .onAppear { refresh() }
        .sheet(item: $assignment) { value in
            AssignmentEditor(inbox: inbox, room: room, people: info?.members ?? [], value: value, saved: refresh)
        }
        .sheet(item: $editing) { meeting in
            MeetingEditor(inbox: inbox, room: room, meeting: meeting, people: info?.members ?? [], saved: refresh)
        }
        .alert("이 할 일을 삭제할까요?", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
               presenting: removing) { task in
            Button("취소", role: .cancel) {}
            Button("삭제", role: .destructive) {
                work.run(inbox) { try await inbox.api.deleteTask(task.id); try await load() }
            }
        } message: { Text(verbatim: $0.body) }
    }

    private var taskList: some View {
        Group {
            HStack {
                Picker("진행 상태", selection: $filter) {
                    Text("전체").tag("ALL")
                    ForEach(["OPEN","DOING","DONE"], id: \.self) { Text(states[$0]!).tag($0) }
                }.labelsHidden().pickerStyle(.segmented)
                Button("할 일 배정", systemImage: "plus") { assignment = Assignment() }
                    .disabled(info?.members.isEmpty != false)
            }
            let tasks = (info?.tasks ?? []).filter { filter == "ALL" || $0.state == filter }
            if tasks.isEmpty && !work.busy { Text("표시할 할 일이 없습니다.").foregroundStyle(.secondary) }
            ForEach(tasks) { task in taskRow(task) }
        }
    }

    private func taskRow(_ task: TeamTask) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            Divider()
            Text(verbatim: task.body).font(.headline)
            HStack {
                Text(states[task.state] ?? task.state).foregroundStyle(Color.brand)
                Text(task.assignee)
                if let due = task.due { Text(due) }
                Spacer()
                if task.editable { Button("수정") { assignment = Assignment(task: task) } }
                if task.removable { Button("삭제", role: .destructive) { removing = task } }
            }.font(.callout)
        }
    }

    private var meetingList: some View {
        Group {
            if list.isEmpty && !work.busy { Text("일정 투표를 마친 뒤 약속을 확정하면 여기에 표시됩니다.").foregroundStyle(.secondary) }
            ForEach(list) { meeting in
                DisclosureGroup {
                    meetingRow(meeting)
                    ForEach((info?.tasks ?? []).filter { $0.meetingId == meeting.id }) { task in taskRow(task) }
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(meeting.title).font(.headline)
                            Text(meeting.at.shortStamp + " (한국 시각)").foregroundStyle(.secondary)
                        }
                        Spacer()
                        let mine = meeting.replies.first { $0.mine }?.answer
                        Text(mine.flatMap { answers[$0] } ?? "응답 전").foregroundStyle(.secondary)
                    }
                }
                Divider()
            }
            if page > 0 || more {
                HStack {
                    Button("이전") { loadPage(page - 1) }.disabled(page == 0)
                    Text("\(page + 1)페이지").foregroundStyle(.secondary)
                    Button("다음") { loadPage(page + 1) }.disabled(!more)
                }
            }
        }
    }

    private func meetingRow(_ meeting: Meeting) -> some View {
        VStack(alignment: .leading, spacing: 9) {
            let mine = meeting.replies.first { $0.mine }?.answer
            HStack {
                ForEach(["YES","NO","MAYBE"], id: \.self) { answer in
                    Button {
                        work.run(inbox) {
                            try await inbox.api.attend(room.id, meeting: meeting.id, answer: answer)
                            try await load()
                        }
                    } label: {
                        Text((mine == answer ? "✓ " : "") + answers[answer]!)
                            .foregroundStyle(mine == answer ? Color.brand : .primary)
                    }
                }
                Spacer()
                Button(meeting.manager ? "회의록 · 일정 수정" : "공동 회의록") { editing = meeting }
                if meeting.manager && meeting.repeatable {
                    Button("주간 반복") { repeating = meeting; weeks = 1 }
                }
            }
            if repeating?.id == meeting.id {
                HStack {
                    Stepper("매주 같은 시각에 \(weeks)회 추가", value: $weeks, in: 1...12)
                    Button("취소") { repeating = nil }
                    Button("추가") {
                        work.run(inbox, success: "반복 일정을 등록했습니다.") {
                            try await inbox.api.repeatMeeting(room.id, meeting: meeting.id, weeks: weeks)
                            repeating = nil
                            try await load()
                        }
                    }
                }
            }
            if !meeting.replies.isEmpty {
                Text(meeting.replies.map { $0.name + " · " + (answers[$0.answer] ?? $0.answer) }.joined(separator: "   "))
                    .font(.callout).foregroundStyle(.secondary)
            }
            if let notes = meeting.notes?.nonempty { Text(verbatim: notes).lineLimit(3).textSelection(.enabled) }
            Button("이 모임에 할 일 배정") { assignment = Assignment(meeting: meeting.id) }.buttonStyle(.link)
        }
    }

    private func load(index: Int? = nil) async throws {
        info = try await inbox.api.info(room.id)
        if meetings {
            let next = index ?? page
            let rows = try await inbox.api.meetings(room.id, page: next)
            list = rows
            page = next
            more = rows.count == 10
        }
    }

    private func loadPage(_ index: Int) { work.run(inbox) { try await load(index: index) } }
    private func refresh() { loadPage(page) }
}

private struct AssignmentEditor: View {
    let inbox: Inbox
    let room: Room
    let people: [RoomInfo.Person]
    let value: Assignment
    let saved: () -> Void
    @State private var work = WorkState()
    @State private var text = ""
    @State private var person = 0
    @State private var state = "OPEN"
    @State private var deadline = false
    @State private var due = Date()
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ToolSheet(title: value.task == nil ? "그룹 할 일 배정" : "할 일 수정", work: work) {
            TextField("할 일 (최대 255자)", text: $text, axis: .vertical).lineLimit(3...6)
            Picker("담당자", selection: $person) {
                Text("선택").tag(0)
                ForEach(people) { Text($0.name).tag($0.id) }
            }.disabled(value.task?.removable == false)
            if value.task != nil {
                Picker("진행 상태", selection: $state) {
                    ForEach(["OPEN","DOING","DONE"], id: \.self) { Text(states[$0]!).tag($0) }
                }
            }
            HStack {
                Toggle("마감일", isOn: $deadline)
                if deadline { DatePicker("마감일", selection: $due, displayedComponents: .date).labelsHidden() }
            }
            HStack {
                Text("\(text.trimmed.utf16.count)/255").foregroundStyle(.secondary)
                Spacer()
                Button("저장") {
                    work.run(inbox) {
                        try await inbox.api.saveTask(room.id, task: value.task, text: text, assignee: person,
                                                     due: deadline ? due.dayKey : nil, state: state,
                                                     meeting: value.meeting, requestID: value.id)
                        dismiss()
                        saved()
                    }
                }.buttonStyle(.borderedProminent).disabled(person == 0 || !(1...255).contains(text.trimmed.utf16.count))
            }
        }.onAppear {
            text = value.task?.body ?? value.text
            person = value.task?.assigneeId ?? inbox.api.member.number ?? 0
            state = value.task?.state ?? "OPEN"
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = "yyyy-MM-dd"
            if let date = value.task?.due.flatMap(formatter.date) {
                due = date
                deadline = true
            }
        }
    }
}

private struct MeetingEditor: View {
    let inbox: Inbox
    let room: Room
    let meeting: Meeting
    let people: [RoomInfo.Person]
    let saved: () -> Void
    @State private var work = WorkState()
    @State private var notes = ""
    @State private var date = Date()
    @State private var task: Assignment?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ToolSheet(title: meeting.title, work: work) {
            if meeting.manager {
                DatePicker("모임 시각 (한국)", selection: $date).environment(\.timeZone, KoreaTime.zone)
            }
            Text("공동 회의록").font(.headline)
            TextEditor(text: $notes).font(.body).frame(height: 167).padding(6)
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(.secondary.opacity(0.3)))
            Text("\(notes.utf16.count)/8,000자 · 배정한 할 일은 회의록 저장과 별도로 등록됩니다.").font(.caption)
            HStack {
                Button("회의록에서 할 일 배정") {
                    task = Assignment(meeting: meeting.id, text: String(notes.trimmed.prefix(255)))
                }
                Spacer()
                Button("회의록 저장") {
                    work.run(inbox) {
                        let changed = KoreaTime.stamp(date) != String(meeting.at.prefix(16))
                        try await inbox.api.editMeeting(room.id, meeting: meeting, notes: notes, at: changed ? date : nil)
                        dismiss()
                        saved()
                    }
                }.buttonStyle(.borderedProminent).disabled(notes.utf16.count > 8000)
            }
        }
        .onAppear {
            date = KoreaTime.date(meeting.at) ?? Date()
            notes = meeting.notes ?? ""
        }
        .sheet(item: $task) { AssignmentEditor(inbox: inbox, room: room, people: people, value: $0, saved: saved) }
    }
}
