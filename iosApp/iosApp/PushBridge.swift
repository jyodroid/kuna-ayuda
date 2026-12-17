import UIKit
import UserNotifications
import ComposeApp
#if canImport(FirebaseMessaging)
import FirebaseCore
import FirebaseMessaging
#endif
#if canImport(FirebaseMessaging)
// Opt-out must delete the installation too: fail the build rather than silently skip it.
#if !canImport(FirebaseInstallations)
#error("FirebaseInstallations is needed to delete the Firebase installation on opt-out")
#endif
import FirebaseInstallations
#endif

/// Quake-alert push on iOS. The Kotlin side (`IosPush`, `ui/platform/PushMessaging.ios.kt`) decides what
/// to subscribe; this file only talks to Firebase and to iOS. Without the FirebaseMessaging package (or
/// without GoogleService-Info.plist) no bridge is installed, and the app simply has no quake alerts.
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    #if canImport(FirebaseMessaging)
    private var bridge: FirebasePushBridge?
    #endif

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        // Before launch ends, or a tap that launched the app would be missed.
        UNUserNotificationCenter.current().delegate = self
        #if canImport(FirebaseMessaging)
        if Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil {
            FirebaseApp.configure()
            let bridge = FirebasePushBridge()
            Messaging.messaging().delegate = bridge
            IosPush.shared.bridge = bridge
            self.bridge = bridge
        }
        #endif
        // Koin, the permission check, a restored-backup cleanup, and (opted in only) the APNs token.
        IosPush.shared.onLaunch()
        NotificationCenter.default.addObserver(
            self, selector: #selector(clearStaleAlerts),
            name: UIApplication.didBecomeActiveNotification, object: nil
        )
        return true
    }

    /// Each time the app comes to the front: quake alerts over an hour old leave Notification Center
    /// (no longer news; the quake stays in the feed). Newer ones, even of other quakes, stay.
    @objc private func clearStaleAlerts() {
        let center = UNUserNotificationCenter.current()
        center.getDeliveredNotifications { notes in
            let stale = notes.filter { note in
                IosPush.shared.isStaleAlert(
                    data: self.stringData(note.request.content.userInfo),
                    deliveredAtMillis: Int64(note.date.timeIntervalSince1970 * 1000)
                )
            }.map { $0.request.identifier }
            if !stale.isEmpty { center.removeDeliveredNotifications(withIdentifiers: stale) }
        }
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        #if canImport(FirebaseMessaging)
        bridge?.apnsRegistered(deviceToken)
        #endif
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        #if canImport(FirebaseMessaging)
        bridge?.apnsFailed()
        #endif
    }

    /// An alert while the app is open: shown only if it still matches the user's settings.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        IosPush.shared.shouldPresent(data: stringData(notification.request.content.userInfo)) { show in
            completionHandler(show.boolValue ? [.banner, .list, .sound] : [])
        }
    }

    /// A tapped alert opens that quake's "what to do now".
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        if response.actionIdentifier == UNNotificationDefaultActionIdentifier {
            IosPush.shared.onAlertTapped(data: stringData(response.notification.request.content.userInfo))
        }
        completionHandler()
    }

    /// The FCM `data` fields arrive as top-level keys of the APNs payload, next to `aps`.
    private func stringData(_ userInfo: [AnyHashable: Any]) -> [String: String] {
        var data: [String: String] = [:]
        for (key, value) in userInfo {
            if let k = key as? String, let v = value as? String { data[k] = v }
        }
        return data
    }
}

#if canImport(FirebaseMessaging)
/// Firebase Messaging for the Kotlin side. Every call answers exactly once through `done`.
final class FirebasePushBridge: NSObject, IosPushBridge, MessagingDelegate {
    /// `enable` calls waiting for APNs to hand over the device token (main thread only).
    private var waiting: [PushDone] = []
    private var apnsReady = false

    var isAutoInitOn: Bool { Messaging.messaging().isAutoInitEnabled }

    func registerAtLaunch() {
        UIApplication.shared.registerForRemoteNotifications()
    }

    func enable(done: PushDone) {
        Messaging.messaging().isAutoInitEnabled = true
        DispatchQueue.main.async {
            if self.apnsReady {
                self.fetchToken(done)
            } else {
                self.waiting.append(done)
                UIApplication.shared.registerForRemoteNotifications()
            }
        }
    }

    func apnsRegistered(_ token: Data) {
        // Swizzling is off (Info.plist), so Firebase gets the APNs token from here.
        Messaging.messaging().apnsToken = token
        apnsReady = true
        #if DEBUG
        // For Apple's Push Notifications console (icloud.developer.apple.com → Send → device-token).
        // Debug builds only: App Store / TestFlight builds never log it.
        print("[Kuna] APNs device token: \(token.map { String(format: "%02x", $0) }.joined())")
        #endif
        let pending = waiting
        waiting = []
        pending.forEach(fetchToken)
    }

    func apnsFailed() {
        let pending = waiting
        waiting = []
        pending.forEach { $0.done(ok: false) }
    }

    private func fetchToken(_ done: PushDone) {
        Messaging.messaging().token { token, error in
            done.done(ok: token != nil && error == nil)
        }
    }

    /// Opt-out leaves no Firebase identifier: the token (and with it every topic), then the installation.
    func disable(done: PushDone) {
        Messaging.messaging().isAutoInitEnabled = false
        Messaging.messaging().deleteToken { error in
            guard error == nil else {
                done.done(ok: false)
                return
            }
            Installations.installations().delete { error in done.done(ok: error == nil) }
        }
    }

    func subscribe(topic: String, done: PushDone) {
        Messaging.messaging().subscribe(toTopic: topic) { error in done.done(ok: error == nil) }
    }

    func unsubscribe(topic: String, done: PushDone) {
        Messaging.messaging().unsubscribe(fromTopic: topic) { error in done.done(ok: error == nil) }
    }

    func messaging(_ messaging: Messaging, didReceiveRegistrationToken fcmToken: String?) {
        if fcmToken != nil { IosPush.shared.onTokenRefresh() }
    }
}
#endif
