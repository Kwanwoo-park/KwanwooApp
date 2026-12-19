import AppKit
import UserNotifications

struct DesktopNotification: Decodable, Sendable {
    let notiGroup: String
    let url: String
    let readStatus: String
    var destination: (room: String, call: String?)? {
        if notiGroup == "CHAT", RoomInvite.valid(url) { return (url, nil) }
        guard notiGroup == "CALL", let parts = URLComponents(string: url), parts.scheme == nil,
              parts.host == nil, parts.path == "/chat/chatRoom", let fields = parts.queryItems,
              let room = fields.first(where: { $0.name == "roomId" })?.value,
              let call = fields.first(where: { $0.name == "callId" })?.value,
              RoomInvite.valid(room), RoomInvite.valid(call) else { return nil }
        return (room, call)
    }
}

extension ChatAPI {
    func desktopPush(id: UUID, token: Data?) async throws {
        let path = "/api/mobile/push/devices/" + id.uuidString.lowercased()
        if let token {
            let hex = token.map { String(format: "%02x", $0) }.joined()
            try await write(path, method: "PUT", fields: ["token": .text(hex), "platform": .text("MACOS"),
                                                           "actions": .flag(true)])
        } else {
            _ = try await request(path, method: "DELETE")
        }
    }
}

@MainActor final class DesktopDelegate: NSObject, NSApplicationDelegate {
    func applicationWillFinishLaunching(_ notification: Notification) {
        MacAlerts.shared.install()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }

    func application(_ application: NSApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data) {
        Task { await MacAlerts.shared.register(token) }
    }

    func application(_ application: NSApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        MacAlerts.shared.registrationFailed()
    }
}

struct AlertAction: Sendable {
    static let accept = "KW_ACCEPT"
    static let decline = "KW_DECLINE"
    let text, message: String?
    let action: String
    let notificationID: Int?
    let session: String?
    let room: String?
    let call: String?
    let received = Date()

    init(action: String, info: [AnyHashable: Any], text: String? = nil) {
        self.text = text
        message = info["message"] as? String
        self.action = action
        notificationID = (info["studyNotificationId"] as? String).flatMap(Int.init) ?? info["studyNotificationId"] as? Int
        session = info["session"] as? String
        room = info["room"] as? String
        call = info["call"] as? String
    }
}
