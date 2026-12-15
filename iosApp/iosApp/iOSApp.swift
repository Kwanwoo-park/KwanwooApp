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
    @UIApplicationDelegateAdaptor(StudyAppDelegate.self) private var delegate

    @Environment(\.scenePhase) private var phase

    init() {
        IosExtensionsKt.configureIosExtensions(path: SharedStorage.directory?.path) {
            WidgetCenter.shared.reloadTimelines(ofKind: SharedStorage.todoWidgetKind)
        }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .ignoresSafeArea()
                .onOpenURL { url in
                    if url.scheme == "kwanwooapp", url.host == "todos", ["/today", "/overdue"].contains(url.path) {
                        MobileHostKt.openTodoWidget(filter: String(url.path.dropFirst()))
                    } else {
                        OAuthCallbackKt.handleOAuthCallback(url: url.absoluteString)
                    }
                }
                .task(id: phase) {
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
        return true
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
            MobilePushKt.onPushOpened(id: id)
        }
        completion()
    }
}
