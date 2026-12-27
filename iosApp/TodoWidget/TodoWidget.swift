import SwiftUI
import WidgetKit

private let seoul = TimeZone(identifier: "Asia/Seoul") ?? .current

struct TaskPreview: Decodable {
    let title: String
    let due: String
    let start: String?
}

struct Snapshot: Decodable {
    let updated: Double
    let items: [TaskPreview]
}

struct TodoEntry: TimelineEntry {
    let date: Date
    let snapshot: Snapshot?
}

private struct TodoProvider: TimelineProvider {
    func placeholder(in context: Context) -> TodoEntry { TodoEntry(date: Date(), snapshot: nil) }

    private func entry(at date: Date) -> TodoEntry {
        let data = SharedStorage.todoSnapshot.flatMap { try? Data(contentsOf: $0) }
        let snapshot = data.flatMap { try? JSONDecoder().decode(Snapshot.self, from: $0) }
        return TodoEntry(date: date, snapshot: snapshot)
    }

    func getSnapshot(in context: Context, completion: @escaping (TodoEntry) -> Void) {
        completion(entry(at: Date()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<TodoEntry>) -> Void) {
        let now = Date()
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = seoul
        let nextHour = now.addingTimeInterval(3600)
        let midnight = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: now)) ?? nextHour
        let entries = [entry(at: now), entry(at: midnight)]
        completion(Timeline(entries: entries, policy: .after(min(midnight, nextHour))))
    }
}

private struct TodoView: View {
    let entry: TodoEntry
    @Environment(\.widgetFamily) private var family

    private var today: String {
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.timeZone = seoul
        format.dateFormat = "yyyy-MM-dd"
        return format.string(from: entry.date)
    }

    private func section(_ title: String, _ filter: String, _ items: [TaskPreview]) -> some View {
        Link(destination: URL(string: "kwanwooapp://todos/\(filter)")!) {
            VStack(alignment: .leading, spacing: 5) {
                Text(title).font(.headline)
                if items.isEmpty {
                    Text(entry.snapshot == nil ? "앱 열기" : "항목 없음").font(.caption).foregroundStyle(.secondary)
                } else {
                    ForEach(Array(items.prefix(family == .systemLarge ? 4 : 2).enumerated()), id: \.offset) { _, task in
                        Text(task.title).lineLimit(1).font(.subheadline)
                    }
                }
                Spacer(minLength: 0)
            }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }

    var body: some View {
        let tasks = entry.snapshot?.items ?? []
        let date = today
        let content = VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top) {
                section("오늘 할 일", "today", tasks.filter { ($0.start ?? $0.due) <= date && date <= $0.due })
                Divider()
                section("기한 지남", "overdue", tasks.filter { $0.due < date })
            }.privacySensitive()
            if let updated = entry.snapshot?.updated {
                Text("마지막 갱신 \(Date(timeIntervalSince1970: updated / 1000).formatted(.dateTime.month().day().hour().minute()))")
                    .font(.caption2).foregroundStyle(.secondary)
            } else {
                Text("앱에서 로그인해 주세요").font(.caption2).foregroundStyle(.secondary)
            }
        }.widgetURL(URL(string: "kwanwooapp://todos/today"))
        if #available(iOSApplicationExtension 17.0, *) {
            content.containerBackground(.background, for: .widget)
        } else {
            content.padding()
        }
    }
}

@main
struct TodoWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: SharedStorage.todoWidgetKind, provider: TodoProvider()) { TodoView(entry: $0) }
            .configurationDisplayName("오늘 할 일")
            .description("오늘 진행 중이거나 기한이 지난 할 일을 확인합니다.")
            .supportedFamilies([.systemMedium, .systemLarge])
    }
}
