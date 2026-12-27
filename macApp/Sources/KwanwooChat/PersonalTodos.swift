import SwiftUI

struct PersonalTodo: Decodable, Identifiable, Sendable {
    let id: Int
    let content: String
    let completed: Bool
    let startDate, dueDate, sourceUrl, frequency: String?
    let repeatActive: Bool?
    let seriesId: Int?
}

struct TodoSchedule {
    enum Mode { case none, day, period }
    var mode: Mode
    var start: Date
    var end: Date

    init(_ item: PersonalTodo? = nil) {
        let due = item?.dueDate.flatMap { KoreaTime.date($0 + "T12:00") } ?? Date()
        end = due
        start = item?.startDate.flatMap { KoreaTime.date($0 + "T12:00") } ?? due
        mode = item?.startDate != nil ? .period : (item?.dueDate != nil ? .day : .none)
    }

    var startDate: String? { mode == .period ? String(KoreaTime.stamp(start).prefix(10)) : nil }
    var dueDate: String? { mode != .none ? String(KoreaTime.stamp(end).prefix(10)) : nil }

    static func validate(start: String?, due: String?, recurring: Bool) throws {
        guard let start else { return }
        guard !recurring, let due, due >= start else {
            throw ChatError.rejected(400, "여러 날 일정은 반복할 수 없으며 종료일은 시작일과 같거나 늦어야 합니다.")
        }
    }
}

struct TodoDateFields: View {
    @Binding var dates: TodoSchedule
    var allowPeriod = true

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Picker("일정", selection: $dates.mode) {
                Text("날짜 없음").tag(TodoSchedule.Mode.none)
                Text("하루").tag(TodoSchedule.Mode.day)
                if allowPeriod { Text("여러 날").tag(TodoSchedule.Mode.period) }
            }.pickerStyle(.segmented)
            if dates.mode == .period {
                DatePicker("시작일", selection: $dates.start, displayedComponents: .date)
                    .onChange(of: dates.start) { _, start in
                        if dates.end < start { dates.end = start }
                    }
                DatePicker("종료일", selection: $dates.end, in: dates.start..., displayedComponents: .date)
            } else if dates.mode == .day {
                DatePicker("마감일", selection: $dates.end, displayedComponents: .date)
                    .onChange(of: dates.end) { _, end in dates.start = end }
            }
        }.environment(\.timeZone, KoreaTime.zone)
    }
}

struct TodoPage: Decodable, Sendable {
    let list: [PersonalTodo]
    let page: Int
    let hasNext: Bool
}

enum TodoFilter: String, CaseIterable {
    case all = "전체", open = "미완료", done = "완료", today = "오늘", overdue = "기한 지남", upcoming = "예정"
    var query: [String: String] {
        switch self {
        case .all: [:]
        case .open: ["completed": "false"]
        case .done: ["completed": "true"]
        case .today: ["due": "TODAY"]
        case .overdue: ["due": "OVERDUE"]
        case .upcoming: ["due": "UPCOMING"]
        }
    }
}

extension ChatAPI {
    func todos(_ filter: TodoFilter, page: Int) async throws -> TodoPage {
        var query = filter.query
        query["page"] = String(page)
        query["size"] = "20"
        return try await call("/api/todo", query: query)
    }

    func saveTodo(_ original: PersonalTodo?, content: String, day: String?, frequency: String?, start: String? = nil) async throws {
        let title = content.trimmed
        guard (1...255).contains(title.utf16.count) else { throw ChatError.rejected(400, "할 일을 255자 이내로 입력하세요.") }
        let date = day.map(Field.text) ?? .null
        try TodoSchedule.validate(start: start, due: day, recurring: frequency != nil || original?.seriesId != nil || original?.frequency != nil)
        if let original {
            let path = "/api/todo/\(original.id)"
            if original.content != title { try await write(path, method: "PATCH", fields: ["content": .text(title)]) }
            if original.startDate != start || original.dueDate != day {
                try await write(path + "/due-date", method: "PATCH",
                                fields: ["startDate": start.map(Field.text) ?? .null, "dueDate": date])
            }
        } else {
            var fields: [String: Field] = ["content": .text(title), "dueDate": date]
            if let start { fields["startDate"] = .text(start) }
            if let frequency { fields["frequency"] = .text(frequency) }
            try await write("/api/todo", fields: fields)
        }
    }
}

struct PersonalTodos: View {
    let inbox: Inbox
    @Environment(\.dismiss) private var dismiss
    @State private var filter = TodoFilter.all
    @State private var items: [PersonalTodo] = []
    @State private var next: Int?
    @State private var busy = false
    @State private var issue: String?
    @State private var editor = false
    @State private var original: PersonalTodo?
    @State private var content = ""
    @State private var dates = TodoSchedule()
    @State private var frequency = ""
    @State private var deletion: PersonalTodo?
    @State private var series: PersonalTodo?

    var body: some View {
        VStack(spacing: 14) {
            HStack {
                Text("내 할 일").font(.title2.bold())
                Spacer()
                if busy { ProgressView().controlSize(.small) }
                Button("새로고침", systemImage: "arrow.clockwise") { load() }
                Button("추가", systemImage: "plus") { edit(nil) }.buttonStyle(.borderedProminent)
                Button("닫기") { dismiss() }.keyboardShortcut(.cancelAction)
            }
            Picker("필터", selection: $filter) {
                ForEach(TodoFilter.allCases, id: \.self) { value in Text(value.rawValue).tag(value) }
            }.pickerStyle(.segmented).labelsHidden().onChange(of: filter) { _, _ in load() }
            if let issue, !editor { Text(issue).foregroundStyle(.red) }
            List {
                ForEach(items) { row in
                    HStack(spacing: 12) {
                        Button(row.completed ? "완료 취소" : "완료", systemImage: row.completed ? "checkmark.circle.fill" : "circle") {
                            mutate { try await inbox.api.write("/api/todo/\(row.id)/completion", method: "PATCH",
                                                                fields: ["completed": .flag(!row.completed)]) }
                        }.labelStyle(.iconOnly).font(.title2).buttonStyle(.plain)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(row.content).strikethrough(row.completed)
                            if let due = row.dueDate {
                                Text((row.startDate.map { $0 + " ~ " } ?? "") + due +
                                    (row.frequency == "DAILY" ? " · 매일" : row.frequency == "WEEKLY" ? " · 매주" : ""))
                                    .foregroundStyle(.secondary).font(.caption)
                            }
                        }
                        Spacer()
                        Menu {
                            Button("수정") { edit(row) }
                            if row.repeatActive == true, row.seriesId != nil {
                                Button("반복 중지") { series = row }
                            }
                            Button("삭제", role: .destructive) { deletion = row }
                        } label: { Image(systemName: "ellipsis") }.menuStyle(.borderlessButton).fixedSize()
                    }.padding(.vertical, 6)
                }
                if let next { Button("더 보기") { load(next) } }
            }.overlay {
                if items.isEmpty && !busy && issue == nil { ContentUnavailableView("할 일이 없습니다", systemImage: "checklist") }
            }
        }.padding(20).frame(width: 540, height: 500).disabled(busy)
            .onAppear { load() }
            .sheet(isPresented: $editor) { editForm }
            .alert("이 할 일을 삭제할까요?", isPresented: Binding(get: { deletion != nil }, set: { if !$0 { deletion = nil } }),
                   presenting: deletion) { item in
                Button("삭제", role: .destructive) { remove(String(item.id)) }
                Button("취소", role: .cancel) {}
            }
            .alert("이후 반복을 중지할까요?", isPresented: Binding(get: { series != nil }, set: { if !$0 { series = nil } }),
                   presenting: series) { item in
                Button("반복 중지", role: .destructive) { if let id = item.seriesId { remove("series/\(id)") } }
                Button("취소", role: .cancel) {}
            }
    }

    private var editForm: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(original == nil ? "할 일 추가" : "할 일 수정").font(.title2.bold())
            TextField("할 일", text: $content, axis: .vertical).lineLimit(2...6)
            TodoDateFields(dates: $dates, allowPeriod: original?.seriesId == nil && original?.frequency == nil)
                .onChange(of: dates.mode) { _, mode in if mode != .day { frequency = "" } }
            if dates.mode == .day && original == nil {
                Picker("반복", selection: $frequency) {
                    Text("없음").tag("")
                    Text("매일").tag("DAILY")
                    Text("매주").tag("WEEKLY")
                }
            }
            if let issue { Text(issue).foregroundStyle(.red) }
            HStack {
                Text("\(content.trimmed.utf16.count) / 255").foregroundStyle(.secondary)
                Spacer()
                Button("취소") { editor = false; issue = nil }.keyboardShortcut(.cancelAction)
                Button("저장") {
                    mutate {
                        try await inbox.api.saveTodo(original, content: content,
                            day: dates.dueDate, frequency: frequency.nonempty, start: dates.startDate)
                    }
                }.disabled(!(1...255).contains(content.trimmed.utf16.count)).keyboardShortcut(.defaultAction)
            }
        }.padding(22).frame(width: 390).disabled(busy).interactiveDismissDisabled(busy)
    }

    private func edit(_ item: PersonalTodo?) {
        original = item
        content = item?.content ?? ""
        dates = TodoSchedule(item)
        frequency = ""
        issue = nil
        editor = true
    }

    private func remove(_ suffix: String) {
        mutate { _ = try await inbox.api.request("/api/todo/" + suffix, method: "DELETE") }
    }

    private func mutate(_ operation: @escaping @MainActor () async throws -> Void) {
        load(0, after: operation)
    }

    private func load(_ page: Int = 0, after change: (@MainActor () async throws -> Void)? = nil) {
        guard !busy else { return }
        busy = true
        issue = nil
        Task {
            defer { busy = false }
            do {
                try await change?()
                editor = false
                if page == 0 { items = []; next = nil }
                let result = try await inbox.api.todos(filter, page: page)
                let seen = Set(items.map(\.id))
                items += result.list.filter { !seen.contains($0.id) }
                next = result.hasNext ? result.page + 1 : nil
            } catch {
                if case ChatError.expired = error { inbox.expired = true }
                issue = errorText(error)
            }
        }
    }
}
