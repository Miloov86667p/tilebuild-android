import Foundation
#if canImport(WidgetKit)
import WidgetKit
#endif

/// Общее для приложения и виджета: какая смена сейчас идёт.
enum Shared {
    static let group = "group.app.web.tilebuild"
    static var box: UserDefaults { UserDefaults(suiteName: group) ?? .standard }

    struct Shift: Codable, Equatable { var site: String; var start: Date }

    static var shift: Shift? {
        get { box.data(forKey: "shift").flatMap { try? JSONDecoder().decode(Shift.self, from: $0) } }
        set {
            guard newValue != shift else { return }
            if let v = newValue, let d = try? JSONEncoder().encode(v) { box.set(d, forKey: "shift") } else { box.removeObject(forKey: "shift") }
            #if canImport(WidgetKit)
            WidgetCenter.shared.reloadAllTimelines()
            #endif
        }
    }
    static var lang: String { get { box.string(forKey: "lang") ?? "" } set { box.set(newValue, forKey: "lang") } }
    /// Украинский или русский: как в программе, а если там «как в телефоне» — по языку телефона
    static var uk: Bool { lang == "uk" || (lang != "ru" && !(Locale.preferredLanguages.first ?? "uk").hasPrefix("ru")) }
    static func t(_ ru: String, _ ua: String) -> String { uk ? ua : ru }
}
