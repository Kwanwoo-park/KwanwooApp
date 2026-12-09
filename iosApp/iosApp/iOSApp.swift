import SwiftUI
import UIKit
import UserNotifications
import Shared

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(StudyAppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            ContentView()
                .onOpenURL { url in
                    OAuthCallbackKt.handleOAuthCallback(url: url.absoluteString)
                }
        }
    }
}

final class StudyAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?
    ) -> Bool {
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
        return true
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
            MobilePushKt.openPushNotification(id: id)
        }
        completion()
    }
}
