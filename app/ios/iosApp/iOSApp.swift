import StorymileApp
import SwiftUI

class AppDelegate: NSObject, UIApplicationDelegate {

    private(set) var kmpApplication: KmpApplication!

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        kmpApplication = IosAppGraphKt.createIosApplication(application: application)
        return true
    }

    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String, completionHandler: @escaping () -> Void) {
        Task { @MainActor in
            defer { completionHandler() }
            try? await IosDownloadEventsKt.handleDownloadEvents(kmpApplication: kmpApplication, identifier: identifier)
        }
    }
}

@main
struct iOSApp: App {

    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate

    var body: some Scene {
        WindowGroup {
            ComposeContentView(kmpApplication: appDelegate.kmpApplication)
        }
    }
}
