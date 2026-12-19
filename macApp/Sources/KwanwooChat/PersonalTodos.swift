import SwiftUI

struct PersonalTodo: Decodable, Identifiable, Sendable {
    let id: Int
    let content: String
    let completed: Bool
    let dueDate, sourceUrl, frequency: String?
    let repeatActive: Bool?
    let seriesId: Int?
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

    func saveTodo(_ original: PersonalTodo?, content: String, day: String?, frequency: String?) async throws {
        let title = content.trimmed
        guard (1...255).contains(title.utf16.count) else { throw ChatError.rejected(400, "할 일을 255자 이내로 입력하세요.") }
        let date = day.map(Field.text) ?? .null
        if let original {
            let path = "/api/todo/\(original.id)"
            if original.content != title { try await write(path, method: "PATCH", fields: ["content": .text(title)]) }
            if original.dueDate != day { try await write(path + "/due-date", method: "PATCH", fields: ["dueDate": date]) }
        } else {
            var fields: [String: Field] = ["content": .text(title), "dueDate": date]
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
    @State private var day = Date()
    @State private var dated = false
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
                                Text(due + (row.frequency == "DAILY" ? " · 매일" : row.frequency == "WEEKLY" ? " · 매주" : ""))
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
            Toggle("마감일", isOn: $dated).onChange(of: dated) { _, on in if !on { frequency = "" } }
            if dated {
                DatePicker("날짜", selection: $day, displayedComponents: .date).environment(\.timeZone, KoreaTime.zone)
                if original == nil {
                    Picker("반복", selection: $frequency) {
                        Text("없음").tag("")
                        Text("매일").tag("DAILY")
                        Text("매주").tag("WEEKLY")
                    }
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
                            day: dated ? String(KoreaTime.stamp(day).prefix(10)) : nil, frequency: frequency.nonempty)
                    }
                }.disabled(!(1...255).contains(content.trimmed.utf16.count)).keyboardShortcut(.defaultAction)
            }
        }.padding(22).frame(width: 390).disabled(busy).interactiveDismissDisabled(busy)
    }

    private func edit(_ item: PersonalTodo?) {
        original = item
        content = item?.content ?? ""
        dated = item?.dueDate != nil
        day = item?.dueDate.flatMap { KoreaTime.date($0 + "T12:00") } ?? Date()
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
