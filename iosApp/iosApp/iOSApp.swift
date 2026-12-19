import LocalAuthentication
import BackgroundTasks
import WidgetKit
import SwiftUI
import UIKit
import UserNotifications
import Shared

@MainActor
private func checkWidgetInstallation() async {
    let result = await withCheckedContinuation { continuation in
        WidgetCenter.shared.getCurrentConfigurations { continuation.resume(returning: $0) }
    }
    if case let .success(widgets) = result {
        IosExtensionsKt.setIosWidgetInstalled(value: widgets.contains { $0.kind == SharedStorage.todoWidgetKind })
    }
}

@main
struct iOSApp: App {
    @AppStorage("theme_mode") private var themeMode = "SYSTEM"

    private var preferredScheme: ColorScheme? {
        switch themeMode {
        case "DARK": return .dark
        case "LIGHT": return .light
        default: return nil
        }
    }

    @UIApplicationDelegateAdaptor(StudyAppDelegate.self) private var delegate

    @Environment(\.scenePhase) private var phase

    init() {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        DeviceControlsKt.configureDevice(info: "iOS " + UIDevice.current.systemVersion + " · 앱 " + version,
            saved: UserDefaults.standard.string(forKey: "device_lock") ?? "OFF",
            authenticate: { request in
                let context = LAContext()
                context.localizedFallbackTitle = ""
                guard context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil) else {
                    request.complete(success: false)
                    return
                }
                context.evaluatePolicy(.deviceOwnerAuthenticationWithBiometrics,
                                       localizedReason: "Kwanwoo 앱 잠금 해제") { success, _ in
                    DispatchQueue.main.async { request.complete(success: success) }
                }
            }, save: { UserDefaults.standard.set($0, forKey: "device_lock") })
        IosExtensionsKt.configureIosExtensions(path: SharedStorage.directory?.path) {
            WidgetCenter.shared.reloadTimelines(ofKind: SharedStorage.todoWidgetKind)
        }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .ignoresSafeArea()
                .preferredColorScheme(preferredScheme)
                .overlay {
                    if phase != .active { Color(uiColor: .systemBackground).ignoresSafeArea() }
                }
                .onOpenURL { url in
                    if url.scheme == "kwanwooapp", url.host == "todos", ["/today", "/overdue"].contains(url.path) {
                        MobileHostKt.openTodoWidget(filter: String(url.path.dropFirst()))
                    } else {
                        OAuthCallbackKt.handleOAuthCallback(url: url.absoluteString)
                    }
                }
                .task(id: phase) {
                    if phase == .background { DeviceControlsKt.backgroundLock() }
                    if phase == .active {
                        ShareInboxKt.checkSharedItems()
                        await checkWidgetInstallation()
                    }
                }
        }
    }
}

final class StudyAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    private let refreshId = Bundle.main.bundleIdentifier! + ".todos-refresh"

    private func scheduleWidgetRefresh() {
        let request = BGAppRefreshTaskRequest(identifier: refreshId)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 3600)
        try? BGTaskScheduler.shared.submit(request)
    }

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?
    ) -> Bool {
        registerWidgetRefresh()
        configurePush(application)
        application.shortcutItems = [
            ("memo", "메모 작성", "square.and.pencil"), ("todo", "할 일 추가", "checklist"),
            ("write", "게시글 작성", "photo"), ("chats", "채팅 목록", "bubble.left.and.bubble.right")
        ].map { UIApplicationShortcutItem(type: $0.0, localizedTitle: $0.1, localizedSubtitle: nil,
                                           icon: UIApplicationShortcutIcon(systemImageName: $0.2), userInfo: nil) }
        return true
    }

    func application(_ application: UIApplication, configurationForConnecting session: UISceneSession,
                     options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        if let item = options.shortcutItem { DeviceControlsKt.openShortcut(action: item.type) }
        let config = UISceneConfiguration(name: nil, sessionRole: session.role)
        config.delegateClass = ShortcutDelegate.self
        return config
    }

    private func registerWidgetRefresh() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshId, using: nil) { task in
            self.scheduleWidgetRefresh()
            let work = Task { @MainActor in
                do {
                    await checkWidgetInstallation()
                    let refreshed = try await IosExtensionsKt.refreshIosWidget()
                    task.setTaskCompleted(success: refreshed.boolValue && !Task.isCancelled)
                } catch {
                    task.setTaskCompleted(success: false)
                }
            }
            task.expirationHandler = { work.cancel() }
        }
        scheduleWidgetRefresh()
    }

    private func configurePush(_ application: UIApplication) {
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        let reply = UNTextInputNotificationAction(identifier: "REPLY", title: "답장", options: .authenticationRequired,
                                                  textInputButtonTitle: "전송", textInputPlaceholder: "255자까지 입력")
        let read = UNNotificationAction(identifier: "READ", title: "읽음", options: .authenticationRequired)
        let tasks = [("DONE", "완료"), ("HOUR", "1시간 후"), ("TOMORROW", "내일로")].map {
            UNNotificationAction(identifier: $0.0, title: $0.1, options: .authenticationRequired)
        }
        center.setNotificationCategories([
            UNNotificationCategory(identifier: "STUDY_CHAT", actions: [reply, read], intentIdentifiers: [], options: []),
            UNNotificationCategory(identifier: "STUDY_TODO", actions: tasks, intentIdentifiers: [], options: [])
        ])
        MobilePushKt.configureIosPush {
            DispatchQueue.main.async { application.registerForRemoteNotifications() }
        }
        center.getNotificationSettings { settings in
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                DispatchQueue.main.async { application.registerForRemoteNotifications() }
            default:
                break
            }
        }
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data) {
        let encoded = token.map { String(format: "%02x", $0) }.joined()
        MobilePushKt.registerPushToken(platform: "IOS", token: encoded)
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completion: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completion(notification.request.identifier.hasPrefix("kwanwoo-call-") ? [.sound, .banner] : [])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completion: @escaping () -> Void
    ) {
        if let id = response.notification.request.content.userInfo["studyNotificationId"] as? String {
            let action = response.actionIdentifier
            if ["DONE", "HOUR", "TOMORROW", "REPLY", "READ"].contains(action) {
                let text = (response as? UNTextInputNotificationResponse)?.userText
                Task { @MainActor in
                    defer { completion() }
                    let result = try? await IosExtensionsKt.respondIos(id: id, action: action, text: text)
                    if result?.boolValue == true {
                        if !["REPLY", "READ"].contains(action) { _ = try? await IosExtensionsKt.refreshIosWidget() }
                    } else {
                        let note = UNMutableNotificationContent()
                        note.title = "알림 처리 확인"
                        note.body = "앱에서 처리 결과를 확인해 주세요."
                        note.userInfo = ["studyNotificationId": id]
                        try? await center.add(UNNotificationRequest(identifier: "check-" + id, content: note, trigger: nil))
                    }
                }
                return
            }
            if action == UNNotificationDefaultActionIdentifier { MobilePushKt.onPushOpened(id: id) }
        }
        completion()
    }
}

final class ShortcutDelegate: NSObject, UIWindowSceneDelegate {
    func windowScene(_ windowScene: UIWindowScene, performActionFor shortcutItem: UIApplicationShortcutItem,
                     completionHandler: @escaping (Bool) -> Void) {
        DeviceControlsKt.openShortcut(action: shortcutItem.type)
        completionHandler(true)
    }
}
