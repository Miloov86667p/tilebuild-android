import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    let page = WebVC()

    func application(_ app: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        let w = UIWindow(frame: UIScreen.main.bounds); w.rootViewController = page; w.makeKeyAndVisible(); window = w
        Notes.me.setup()
        Place.me.wake()   // сюда же попадаем, когда систему разбудил приход на объект
        return true
    }
    func application(_ app: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken t: Data) { Notes.token = t.map { String(format: "%02x", $0) }.joined(); page.push() }
    func application(_ app: UIApplication, didFailToRegisterForRemoteNotificationsWithError e: Error) { print("push", e.localizedDescription) }
    func applicationDidBecomeActive(_ app: UIApplication) { app.applicationIconBadgeNumber = 0; Notes.me.refresh(); Place.me.wake(); page.sync() }
}
