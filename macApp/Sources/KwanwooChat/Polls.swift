import SwiftUI

struct PollsView: View {
    private struct Choice: Identifiable {
        let id = UUID()
        var text = ""
    }

    let inbox: Inbox
    let conversation: Conversation
    @State private var work = WorkState()
    @State private var plan: RoomPlan?
    @State private var creating = false
    @State private var title = ""
    @State private var choices = [Choice(), Choice()]
    @State private var hours = 24
    @State private var scheduling: Poll?
    @State private var selected = 0
    @State private var time = Date().addingTimeInterval(86400)
    private var room: String { conversation.room.id }
    private var options: [String] { choices.compactMap { $0.text.nonempty } }

    var body: some View {
        ToolSheet(title: "일정 투표", work: work, reload: refresh) {
            DisclosureGroup("새 투표 만들기", isExpanded: $creating) {
                VStack(spacing: 12) {
                    TextField("질문 (최대 100자)", text: $title)
                    ForEach($choices) { $choice in
                        HStack {
                            TextField("선택지 (최대 80자)", text: $choice.text)
                            if choices.count > 2 {
                                let id = choice.id
                                Button("선택지 삭제", systemImage: "minus.circle") { choices.removeAll { $0.id == id } }
                                    .labelStyle(.iconOnly).buttonStyle(.plain)
                            }
                        }
                    }
                    if choices.count < 5 {
                        Button("선택지 추가", systemImage: "plus") { choices.append(Choice()) }
                            .buttonStyle(.link).frame(maxWidth: .infinity, alignment: .leading)
                    }
                    HStack {
                        Picker("투표 기간", selection: $hours) {
                            Text("1시간").tag(1)
                            Text("1일").tag(24)
                            Text("7일").tag(168)
                        }
                        Button("투표 올리기") {
                            work.run(inbox, success: "투표를 만들었습니다.") {
                                try await inbox.api.makePoll(room, title: title, options: options, hours: hours)
                                title = ""
                                choices = [Choice(), Choice()]
                                creating = false
                                try await reload()
                            }
                        }.disabled(title.trimmed.isEmpty || options.count != choices.count)
                    }
                }.padding(.top, 8)
            }
            if let plan {
                if plan.polls.isEmpty { Text("아직 투표가 없습니다.").foregroundStyle(.secondary) }
                ForEach(plan.polls) { poll in
                    Divider()
                    pollRow(poll, canConfirm: plan.canConfirm.contains(poll.id))
                }
            }
        }
        .onAppear { refresh() }
        .onChange(of: conversation.pollRevision) { _, _ in refresh() }
    }

    private func pollRow(_ poll: Poll, canConfirm: Bool) -> some View {
        VStack(alignment: .leading, spacing: 9) {
            Text(poll.title).font(.headline)
            Text(poll.closed ? "종료됨" : "\(poll.endsAt.shortStamp)까지")
                .font(.caption).foregroundStyle(.secondary)
            ForEach(poll.options.indices, id: \.self) { index in
                HStack {
                    Button {
                        work.run(inbox) {
                            try await inbox.api.vote(room, id: poll.id, index: index)
                            try await reload()
                        }
                    } label: {
                        HStack {
                            Image(systemName: poll.myChoice == index ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(poll.myChoice == index ? Color.brand : .secondary)
                            Text(poll.options[index]).multilineTextAlignment(.leading)
                            Spacer()
                            if poll.counts.indices.contains(index) { Text("\(poll.counts[index])표").monospacedDigit() }
                        }.contentShape(Rectangle())
                    }.buttonStyle(.plain).disabled(poll.closed)
                    if canConfirm && poll.winner(index) {
                        Button("약속 잡기") { scheduling = poll; selected = index }
                    }
                }
            }
            if scheduling?.id == poll.id {
                Text("‘\(poll.options[selected])’로 확정하면 참여자에게 알립니다.").font(.callout)
                HStack {
                    DatePicker("한국 시각", selection: $time, in: Date()...).environment(\.timeZone, KoreaTime.zone)
                    Button("취소") { scheduling = nil }
                    Button("약속 확정") {
                        work.run(inbox, success: "모임과 회의록에서 약속을 확인하세요.") {
                            try await inbox.api.confirm(room, poll: poll.id, option: selected, at: time)
                            scheduling = nil
                            try await reload()
                        }
                    }
                }
            }
        }
    }

    private func reload() async throws { plan = try await inbox.api.plan(room) }
    private func refresh() { work.run(inbox) { try await reload() } }
}
