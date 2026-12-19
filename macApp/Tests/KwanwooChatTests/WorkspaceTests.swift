import AppKit
import SwiftUI
import Testing
@testable import KwanwooChat

@MainActor @Test func workspaceStartsAndSwitchesRoomSubscription() async throws {
    _ = NSApplication.shared
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let host = NSHostingView(rootView: Workspace(inbox: inbox, logout: {})
        .frame(width: 730, height: 500))
    host.frame = NSRect(x: 0, y: 0, width: 730, height: 500)
    func layoutUntilConnected() async throws {
        for _ in 0..<80 {
            host.layoutSubtreeIfNeeded()
            if inbox.active?.connected == true { return }
            try await Task.sleep(for: .milliseconds(15))
        }
        throw ChatError.disconnected
    }
    try await layoutUntilConnected()
    #expect(inbox.active?.messages.first?.text == "내일 만나요")
    inbox.select(inbox.rooms.last)
    try await layoutUntilConnected()
    #expect(inbox.active?.room.id == "d-2")
    #expect(inbox.active?.messages.isEmpty == true)
    #expect(await server.peer.writes.filter { $0.hasPrefix("CONNECT\n") }.count == 1)
}

@MainActor @Test func desktopViewsFitAndRenderWithoutCredentials() async throws {
    _ = NSApplication.shared
    let server = Fixture()
    try await installCallFixtures(server)
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    let media = FakeCallMedia()
    let center = CallCenter(api: inbox.api, makeMedia: { media })
    center.dial(inbox.rooms[0], video: true)
    let call = try #require(center.session)
    defer { center.hangUp() }
    try await waitFor { call.started }
    for id in ["사랑", "민수", "예진"] {
        var joined = call.start.control("ACCEPT")
        joined.senderEmail = id
        await call.receive(joined)
        media.onEvent?(.connection(id, true))
    }
    func render<V: View>(_ view: V, _ name: String, width: CGFloat = 730, height: CGFloat = 500) throws {
        let host = NSHostingView(rootView: view.frame(width: width, height: height).tint(.brand))
        host.frame = NSRect(x: 0, y: 0, width: width, height: height)
        host.layoutSubtreeIfNeeded()
        #expect(host.fittingSize.width <= width && host.fittingSize.height <= height)
        if let folder = ProcessInfo.processInfo.environment["KW_PREVIEW_DIR"] {
            let image = try #require(host.bitmapImageRepForCachingDisplay(in: host.bounds))
            host.cacheDisplay(in: host.bounds, to: image)
            let png = try #require(image.representation(using: .png, properties: [:]))
            try png.write(to: URL(fileURLWithPath: folder).appendingPathComponent(name + ".png"))
        }
    }
    try render(CallView(calls: center, call: call), "group-call")
    try render(LoginView(notice: .constant(nil), submit: { _, _, _, _ in }), "login")
    inbox.calls.record(CallRecord(testInvite, "모임", .missed))
    try render(CallHistory(inbox: inbox), "recent", width: 540, height: 460)
}
