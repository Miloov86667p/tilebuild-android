import UIKit
import UserNotifications

/// Уведомления: от сервера (Apple Push) и местные — об автоматической смене.
final class Notes: NSObject, UNUserNotificationCenterDelegate {
    static let me = Notes()
    static var token: String { get { UserDefaults.standard.string(forKey: "push") ?? "" } set { UserDefaults.standard.set(newValue, forKey: "push") } }
    static var state = "wait"
    var changed: (() -> Void)?

    func setup() {
        let c = UNUserNotificationCenter.current(); c.delegate = self
        c.setNotificationCategories([UNNotificationCategory(identifier: "auto", actions: [UNNotificationAction(identifier: "go", title: Shared.t("Начать смену", "Почати зміну"), options: [])], intentIdentifiers: [])])
        refresh()
    }
    func refresh() {
        UNUserNotificationCenter.current().getNotificationSettings { s in DispatchQueue.main.async {
            switch s.authorizationStatus {
            case .authorized, .provisional, .ephemeral: Notes.state = "on"; UIApplication.shared.registerForRemoteNotifications()
            case .denied: Notes.state = "denied"
            default: Notes.state = "wait"
            }
            self.changed?()
        } }
    }
    func ask() {
        if Notes.state == "denied" { if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }; return }
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in self.refresh() }
    }

    private static func show(_ title: String, _ text: String, id: String, category: String? = nil, info: [String: Any] = [:]) {
        let n = UNMutableNotificationContent(); n.title = title; n.body = text; n.sound = .default; n.userInfo = info
        if let c = category { n.categoryIdentifier = c }
        if #available(iOS 15.0, *) { n.interruptionLevel = .active }
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: n, trigger: nil))
    }
    static func ask(_ s: Rules.Site) { show(Shared.t("Вы на объекте «", "Ви на об’єкті «") + s.name + "»", Shared.t("Начать смену? Удерживайте уведомление и нажмите «Начать смену».", "Почати зміну? Утримуйте сповіщення й натисніть «Почати зміну»."), id: "auto", category: "auto", info: ["site": s.id]) }
    static func started(_ s: Rules.Site, _ d: Date) { let f = DateFormatter(); f.dateFormat = "HH:mm"; show(Shared.t("Смена началась в ", "Зміна почалася о ") + f.string(from: d), s.name, id: "auto") }

    // программа открыта: свои уведомления она показывает внутри
    func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification) async -> UNNotificationPresentationOptions { n.request.trigger is UNPushNotificationTrigger ? [] : [.banner, .sound, .list] }
    func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse) async {
        if r.actionIdentifier == "go", let s = r.notification.request.content.userInfo["site"] as? String { await Place.me.go(s) }
    }
}
