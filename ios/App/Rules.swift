import Foundation

/// Решения автоматической смены отдельно от телефона, чтобы их можно было проверить тестами.
enum Rules {
    struct Site: Equatable { let id: String; let name: String; let lat: Double; let lng: Double; let r: Double }
    static let dwell: TimeInterval = 180            // столько нужно пробыть на объекте
    static let pause: Int64 = 30 * 60_000           // после завершения здесь же сразу не начинаем

    static func sites(_ cfg: [String: Any]) -> [Site] {
        (cfg["sites"] as? [[String: Any]] ?? []).compactMap { s in
            guard let id = s["id"] as? String, !id.isEmpty, let a = (s["a"] as? NSNumber)?.doubleValue, let o = (s["o"] as? NSNumber)?.doubleValue else { return nil }
            return Site(id: id, name: s["n"] as? String ?? "", lat: a, lng: o, r: min(5000, max(100, (s["r"] as? NSNumber)?.doubleValue ?? 150)))
        }
    }

    static func meters(_ a: Double, _ b: Double, _ c: Double, _ d: Double) -> Double {
        let k = Double.pi / 180, x = (c - a) * k, y = (d - b) * k
        let s = pow(sin(x / 2), 2) + cos(a * k) * cos(c * k) * pow(sin(y / 2), 2)
        return 2 * 6_371_000 * asin(min(1, sqrt(s)))
    }

    /// iPhone следит не больше чем за 20 местами: берём ближайшие
    static func nearest(_ l: [Site], _ lat: Double?, _ lng: Double?, _ n: Int = 18) -> [Site] {
        guard let a = lat, let b = lng else { return Array(l.prefix(n)) }
        return Array(l.sorted { meters(a, b, $0.lat, $0.lng) < meters(a, b, $1.lat, $1.lng) }.prefix(n))
    }

    /// Объект, на котором человек стоит (с поправкой на точность, но не больше 50 м)
    static func inside(_ l: [Site], _ lat: Double, _ lng: Double, _ acc: Double) -> Site? {
        l.map { ($0, meters(lat, lng, $0.lat, $0.lng)) }.filter { $0.1 <= $0.0.r + min(max(acc, 0), 50) }.min { $0.1 < $1.1 }?.0
    }

    /// Ответ базы на «смены за 20 часов»: нет ли открытой и не закончил ли он здесь только что
    static func free(_ rows: [[String: Any]], uid: String, site: String, now: Int64) -> Bool {
        for r in rows {
            guard let f = (r["document"] as? [String: Any])?["fields"] as? [String: Any], (f["uid"] as? [String: Any])?["stringValue"] as? String == uid else { continue }
            let out = Api.num(f["outAt"])
            if out == 0 { return false }
            if (f["siteId"] as? [String: Any])?["stringValue"] as? String == site, now - out < pause { return false }
        }
        return true
    }

    static func query(now: Int64) -> [String: Any] {
        ["structuredQuery": ["from": [["collectionId": "checkins"]], "select": ["fields": ["uid", "outAt", "siteId"].map { ["fieldPath": $0] }],
                             "where": ["fieldFilter": ["field": ["fieldPath": "ts"], "op": "GREATER_THAN", "value": Api.int(now - 20 * 3_600_000)]]]]
    }

    static func checkin(uid: String, site: Site, lat: Double, lng: Double, now: Int64) -> [String: Any] {
        ["fields": ["uid": Api.str(uid), "siteId": Api.str(site.id), "siteName": Api.str(site.name), "lat": Api.dbl(lat), "lng": Api.dbl(lng),
                    "dist": Api.int(Int64(meters(lat, lng, site.lat, site.lng))), "ts": Api.int(now), "auto": Api.int(1)]]
    }
}
