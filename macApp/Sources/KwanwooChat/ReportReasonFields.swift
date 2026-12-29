import SwiftUI

struct ReportSelection {
    static let descriptionLimit = 1000
    static let detailLimit = 200

    var reason: ReportReason?
    var detail = ""

    func canSubmit(description: String) -> Bool {
        guard let reason, (1...Self.descriptionLimit).contains(description.trimmed.utf16.count) else { return false }
        return reason != .other || (1...Self.detailLimit).contains(detail.trimmed.utf16.count)
    }
}

struct ReportReasonFields: View {
    @Binding var selection: ReportSelection

    var body: some View {
        Picker("신고 사유", selection: $selection.reason) {
            Text("선택해 주세요").tag(nil as ReportReason?)
            ForEach(ReportReason.allCases, id: \.self) { item in
                Text(item.title).tag(Optional(item))
            }
        }
        if selection.reason == .other {
            TextField("기타 사유 (최대 \(ReportSelection.detailLimit)자)", text: $selection.detail)
        }
    }
}
