import SwiftUI
import UserNotifications
import CryptoKit

@MainActor @Observable
final class MacAlerts: NSObject, UNUserNotificationCenterDelegate {
    private weak var inbox: Inbox?
    static let shared = MacAlerts()
    static let installation: UUID = {
        let key = "desktopPushInstallation"
        if let value = UserDefaults.standard.string(forKey: key), let id = UUID(uuidString: value) { return id }
        let id = UUID()
        UserDefaults.standard.set(id.uuidString, forKey: key)
        return id
    }()
    private var session = UUID().uuidString
    private var pending: AlertAction?
    private(set) var remote = false
    private(set) var registered = false
    private var remoteKey: String { "desktopPush." + preferenceKey }
    var supported: Bool { Bundle.main.object(forInfoDictionaryKey: "DesktopPush") as? Bool == true }
    var canRegister: Bool { supported && enabled && inbox?.api.remembersLogin == true }

    func install() {
        guard Bundle.main.bundleIdentifier == "com.kwanwoo.app.macchat" else { return }
        let center = UNUserNotificationCenter.current()
        self.center = center
        center.delegate = self
        let accept = UNNotificationAction(identifier: AlertAction.accept, title: "받기",
                                          options: [.foreground, .authenticationRequired])
        let decline = UNNotificationAction(identifier: AlertAction.decline, title: "거절",
                                           options: [.foreground, .authenticationRequired, .destructive])
        let reply = UNTextInputNotificationAction(identifier: "KW_REPLY", title: "답장", options: [.authenticationRequired],
                                                   textInputButtonTitle: "전송", textInputPlaceholder: "메시지 입력")
        let read = UNNotificationAction(identifier: "KW_READ", title: "읽음", options: [.authenticationRequired])
        let chat = UNNotificationCategory(identifier: "KW_CHAT", actions: [reply, read], intentIdentifiers: [])
        center.setNotificationCategories([chat, UNNotificationCategory(identifier: "KW_CALL", actions: [accept, decline],
                                                               intentIdentifiers: [], options: [])])
    }

    func setRemote(_ value: Bool) async {
        guard let inbox, !value || canRegister else { return }
        registered = false
        remote = value
        UserDefaults.standard.set(value, forKey: remoteKey)
        if value {
            NSApp.registerForRemoteNotifications()
        } else {
            if supported { NSApp.unregisterForRemoteNotifications() }
            do { try await inbox.api.desktopPush(id: Self.installation, token: nil) }
            catch { problem = "서버에 알림 해제를 전달하지 못했습니다." }
        }
    }

    func registrationFailed() {
        registered = false
        if remote { problem = "Mac 푸시 등록에 실패했습니다. 서명과 알림 권한을 확인하세요." }
    }

    func register(_ token: Data) async {
        guard let inbox, remote, canRegister else { return }
        do {
            try await inbox.api.desktopPush(id: Self.installation, token: token)
            guard self.inbox === inbox else { return }
            guard remote && canRegister else {
                try? await inbox.api.desktopPush(id: Self.installation, token: nil)
                return
            }
            registered = true
            problem = nil
        } catch { if self.inbox === inbox { problem = errorText(error) } }
    }
    private var preferenceKey = ""
    private var center: UNUserNotificationCenter?
    var enabled = false
    var sharedPreview: Bool { inbox?.planner.preview ?? false }
    private(set) var localPreview = false
    var preview: Bool { localPreview && sharedPreview }
    var busy = false
    var problem: String?

    func start(_ inbox: Inbox) {
        guard Bundle.main.bundleIdentifier == "com.kwanwoo.app.macchat" else { return }
        install()
        self.inbox = inbox
        session = UUID().uuidString
        preferenceKey = Data(SHA256.hash(data: Data(inbox.api.member.email.utf8))).base64EncodedString()
        enabled = UserDefaults.standard.bool(forKey: "macChatAlerts." + preferenceKey)
        localPreview = UserDefaults.standard.bool(forKey: "macChatPreview." + preferenceKey)
        registered = false
        problem = nil
        remote = canRegister && UserDefaults.standard.bool(forKey: remoteKey)
        if remote { NSApp.registerForRemoteNotifications() }
        if let pending {
            self.pending = nil
            Task { await handle(pending) }
        }
        inbox.notify = { [weak self] room, message in
            Task { @MainActor in await self?.deliver(room, message) }
        }
    }

    func stop(_ current: Inbox) {
        guard inbox === current else { return }
        inbox?.notify = nil
        inbox = nil
        center?.removeAllDeliveredNotifications()
        registered = false
        remote = false
    }

    func enable(_ value: Bool) async {
        guard let center else { return }
        busy = true
        problem = nil
        defer { busy = false }
        if value {
            do {
                guard try await center.requestAuthorization(options: [.alert, .sound, .badge]) else {
                    problem = "시스템 설정의 알림에서 Kwanwoo Chat을 허용해 주세요."
                    return
                }
            } catch {
                problem = "알림 권한을 확인할 수 없습니다. 시스템 설정의 알림을 확인해 주세요."
                return
            }
        } else {
            center.removeAllDeliveredNotifications()
        }
        if !value && remote { await setRemote(false) }
        enabled = value
        UserDefaults.standard.set(value, forKey: "macChatAlerts." + preferenceKey)
    }

    func permitLocalPreview(_ value: Bool) {
        localPreview = value
        UserDefaults.standard.set(value, forKey: "macChatPreview." + preferenceKey)
        if !value { center?.removeAllDeliveredNotifications() }
    }

    func setPreview(_ value: Bool) {
        busy = true
        Task {
            defer { busy = false }
            guard let inbox else { return }
            do {
                try await inbox.planner.previewSetting(value)
                permitLocalPreview(value)
                problem = nil
            } catch {
                if case ChatError.expired = error { inbox.expired = true }
                problem = errorText(error)
            }
        }
    }

    func updateCall(_ invitation: CallSignal?) async {
        guard let center, let inbox else { return }
        let id = "call." + session
        center.removePendingNotificationRequests(withIdentifiers: [id])
        center.removeDeliveredNotifications(withIdentifiers: [id])
        guard let invitation, enabled else { return }
        do {
            guard try await inbox.planner.allowsAlert(invitation.roomId), !Task.isCancelled,
                  enabled, self.inbox === inbox, invitation.matches(inbox.calls.incoming) else { return }
            let content = UNMutableNotificationContent()
            content.title = preview ? invitation.caller : "Kwanwoo Chat"
            content.body = "\(invitation.label) 요청이 왔습니다."
            content.sound = .default
            content.categoryIdentifier = "KW_CALL"
            content.userInfo = ["room": invitation.roomId, "session": session, "call": invitation.callId]
            try await center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
            if inbox.calls.incoming == nil { center.removeDeliveredNotifications(withIdentifiers: [id]) }
        } catch {
            if case ChatError.expired = error { inbox.expired = true }
            if !Task.isCancelled { problem = "수신 통화 알림을 표시할 수 없습니다." }
        }
    }

    private func deliver(_ room: Room, _ message: Message) async {
        guard enabled, let inbox else { return }
        do {
            guard try await inbox.planner.allowsAlert(room.id) else { return }
        } catch {
            if case ChatError.expired = error { inbox.expired = true }
            problem = "알림 설정을 확인할 수 없어 알림을 보류했습니다."
            return
        }
        guard enabled, inbox.client.current?.messages != false, let center, self.inbox === inbox, inbox.foregroundRoom != room.id,
              inbox.rooms.contains(where: { $0.id == room.id }) else { return }
        let content = UNMutableNotificationContent()
        content.title = preview ? room.title : "Kwanwoo Chat"
        content.body = preview ? String(message.text.prefix(120)) : "새 메시지가 도착했습니다."
        content.sound = .default
        content.threadIdentifier = room.id
        content.categoryIdentifier = "KW_CHAT"
        content.userInfo = ["room": room.id, "session": session, "message": message.id]
        let request = UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil)
        do { try await center.add(request) }
        catch { problem = "알림을 표시하지 못했습니다. 시스템 설정을 확인해 주세요." }
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                             withCompletionHandler completion: @escaping (UNNotificationPresentationOptions) -> Void) {
        // While running, the workspace already applies per-room settings and local preview choices.
        let remote = notification.request.trigger is UNPushNotificationTrigger
        completion(remote ? [] : [.banner, .sound])
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                             withCompletionHandler completion: @escaping () -> Void) {
        let action = AlertAction(action: response.actionIdentifier, info: response.notification.request.content.userInfo, text: (response as? UNTextInputNotificationResponse)?.userText)
        Task { @MainActor [weak self] in await self?.handle(action) }
        completion()
    }

    private func handle(_ request: AlertAction) async {
        guard [UNNotificationDefaultActionIdentifier, AlertAction.accept, AlertAction.decline, "KW_REPLY", "KW_READ"].contains(request.action),
              Date().timeIntervalSince(request.received) < 45 else { return }
        guard let inbox else { if request.notificationID != nil { pending = request }; return }
        guard enabled else { return }
        var roomID = request.room
        var callID = request.call
        do {
            if let id = request.notificationID {
                guard remote, id > 0 else { return }
                let notification: DesktopNotification = try await inbox.api.call("/api/mobile/push/notifications/\(id)")
                guard let route = notification.destination, self.inbox === inbox else { return }
                roomID = route.room
                callID = route.call
            } else if request.session != session { return }
            guard let roomID else { return }
            if !inbox.rooms.contains(where: { $0.id == roomID }) { await inbox.refresh() }
            guard self.inbox === inbox, let room = inbox.rooms.first(where: { $0.id == roomID }) else { return }
            if ["KW_REPLY", "KW_READ"].contains(request.action) {
                guard callID == nil, !inbox.calls.locked else { return }
                var body = ["action": request.action, "key": UUID().uuidString.lowercased()]
                body["text"] = request.text
                body["through"] = request.message
                body["notification"] = request.notificationID.map(String.init)
                try await inbox.api.request("/api/chat/rooms/" + inbox.api.key(roomID) + "/alert", body: body)
                await inbox.refresh()
                return
            }
            NSApp.activate(ignoringOtherApps: true)
            if let window = NSApp.windows.first(where: { !($0 is NSPanel) && $0.canBecomeMain }) {
                if window.isMiniaturized { window.deminiaturize(nil) }
                window.makeKeyAndOrderFront(nil)
            }
            if request.action == UNNotificationDefaultActionIdentifier { inbox.select(room) }
            guard let callID else { return }
            let live = try await inbox.api.incomingCall(roomID)
            guard self.inbox === inbox, enabled else { return }
            guard let live, live.callId == callID, live.roomId == roomID else {
                if request.action != UNNotificationDefaultActionIdentifier {
                    inbox.listError = "이미 종료되었거나 다른 기기에서 응답한 통화입니다."
                }
                return
            }
            inbox.calls.receive(live)
            guard live.matches(inbox.calls.incoming) else { return }
            if request.action == AlertAction.accept { inbox.calls.accept(title: room.title) }
            if request.action == AlertAction.decline { await inbox.calls.decline() }
        } catch {
            if self.inbox === inbox { inbox.listError = errorText(error) }
        }
    }
}

struct AlertPreferences: View {
    let alerts: MacAlerts
    let calls: CallCenter
    @State private var shown = false

    var body: some View {
        Button("맥 알림", systemImage: alerts.enabled ? "bell.fill" : "bell") { shown = true }
            .buttonStyle(.plain).labelStyle(.iconOnly)
            .foregroundStyle(alerts.enabled ? Color.brand : .secondary)
            .help("맥 알림 설정")
            .popover(isPresented: $shown, arrowEdge: .top) {
                VStack(alignment: .leading, spacing: 14) {
                    Text("메시지와 통화 알림").font(.headline)
                    Toggle("이 Mac에서 알림 받기", isOn: Binding(get: { alerts.enabled }, set: { value in
                        Task { await alerts.enable(value) }
                    })).disabled(alerts.busy)
                    Toggle("앱 종료 후에도 푸시 받기", isOn: Binding(get: { alerts.remote }, set: { value in
                        Task { await alerts.setRemote(value) }
                    })).disabled(!alerts.canRegister || alerts.busy)
                    Text(!alerts.supported ? "푸시 권한으로 서명한 앱에서 사용할 수 있습니다." :
                         !calls.api.remembersLogin ? "자동 로그인 시 사용할 수 있습니다." :
                         alerts.registered ? "푸시가 등록되었습니다." : "원격 알림에는 메시지 내용을 표시하지 않습니다.")
                        .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    Toggle("알림 내용 미리보기 (기기 간 공유)", isOn: Binding(get: { alerts.sharedPreview }, set: alerts.setPreview))
                        .disabled(!alerts.enabled || alerts.busy)
                    if alerts.sharedPreview {
                        Toggle("이 Mac에 방 이름과 내용 표시", isOn: Binding(get: { alerts.localPreview }, set: alerts.permitLocalPreview))
                            .disabled(!alerts.enabled || alerts.busy)
                    }
                    Divider()
                    Toggle("통화 수신 허용 (기기 간 공유)", isOn: Binding(get: { calls.alertsAllowed ?? false }, set: { value in
                        Task { await calls.preferences(value) }
                    })).disabled(calls.settingBusy || calls.alertsAllowed == nil)
                    if let error = calls.preferenceError { Text(error).foregroundStyle(.red) }
                    Text("통화 수신을 끄면 모든 기기에서 전화를 받지 않습니다.")
                        .font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    if let problem = alerts.problem { Text(problem).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true) }
                }.frame(width: 250, alignment: .leading).padding(18)
                .task { await calls.preferences() }
            }
    }
}
