import SwiftUI

struct SheetHeader<Actions: View>: View {
    let title: Text
    let busy: Bool
    var spacing: CGFloat?
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        HStack(spacing: spacing) {
            title.font(.title2.bold())
            Spacer()
            if busy { ProgressView().controlSize(.small) }
            actions()
        }
    }
}

struct SheetCloseButton: View {
    var systemImage: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Button { dismiss() } label: {
            if let systemImage {
                Label("닫기", systemImage: systemImage)
            } else {
                Text("닫기")
            }
        }.keyboardShortcut(.cancelAction)
    }
}
