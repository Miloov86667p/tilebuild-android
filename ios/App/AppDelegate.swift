import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    /// Экран программы один; создаётся, когда его впервые показывают (при фоновом запуске он не нужен)
    static var page: WebVC?

    func application(_ app: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        Notes.me.setup()
        Place.me.wake()   // сюда же попадаем, когда систему разбудил приход на объект
        return true
    }
    func application(_ app: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken t: Data) { Notes.token = t.map { String(format: "%02x", $0) }.joined(); AppDelegate.page?.push() }
    func application(_ app: UIApplication, didFailToRegisterForRemoteNotificationsWithError e: Error) { print("push", e.localizedDescription) }
    func application(_ app: UIApplication, configurationForConnecting s: UISceneSession, options: UIScene.ConnectionOptions) -> UISceneConfiguration { UISceneConfiguration(name: "Main", sessionRole: s.role) }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let s = scene as? UIWindowScene else { return }
        let p = AppDelegate.page ?? WebVC(); AppDelegate.page = p
        let w = UIWindow(windowScene: s); w.rootViewController = p; w.makeKeyAndVisible(); window = w
    }
    func sceneDidBecomeActive(_ scene: UIScene) { UIApplication.shared.applicationIconBadgeNumber = 0; Notes.me.refresh(); Place.me.wake(); AppDelegate.page?.sync() }
}
