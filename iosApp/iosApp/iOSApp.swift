import SwiftUI

@main
struct iOSApp: App {
    // Quake-alert push: APNs registration and notification taps arrive through the app delegate.
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
