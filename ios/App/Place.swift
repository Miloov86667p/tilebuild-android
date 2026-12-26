import CoreLocation
import UIKit
import UserNotifications

/// Геолокация: разовый запрос для отметки, передача места во время смены и автоматическая смена.
/// До начала смены место из телефона никуда не уходит.
final class Place: NSObject, CLLocationManagerDelegate {
    static let me = Place()
    private let one = CLLocationManager()      // разовые запросы
    private let live = CLLocationManager()     // смена и ожидание на объекте
    private let area = CLLocationManager()     // границы объектов
    private let box = UserDefaults.standard
    var changed: (() -> Void)?                 // сообщить странице: разрешение или смена изменились

    private(set) var track: [String: Any]?
    private(set) var auto: [String: Any]?
    private var lastSent = Date.distantPast
    private var waiting: (site: Rules.Site, since: Date)?
    private var tick: Timer?
    private var busy = false
    private var asks: [(id: String, until: Date, done: (Result<CLLocation, NSError>) -> Void)] = []
    private var watch: [String: (CLLocation) -> Void] = [:]
    private var wantAlways = false

    private override init() {
        super.init()
        for m in [one, live, area] { m.delegate = self }
        one.desiredAccuracy = kCLLocationAccuracyBest
        live.pausesLocationUpdatesAutomatically = false
        live.activityType = .other
        track = load("track"); auto = load("auto")
    }
    private func load(_ k: String) -> [String: Any]? { box.data(forKey: k).flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } }
    private func save(_ k: String, _ v: [String: Any]?) { if let v = v { box.set(Api.json(v), forKey: k) } else { box.removeObject(forKey: k) } }

    // ---------- разрешения ----------
    var status: CLAuthorizationStatus { one.authorizationStatus }
    var webState: String { switch status { case .authorizedAlways, .authorizedWhenInUse: return "granted"; case .denied, .restricted: return "denied"; default: return "prompt" } }
    var autoState: String { status == .authorizedAlways ? "ok" : "need" }

    func askAlways() {
        switch status {
        case .notDetermined: wantAlways = true; one.requestWhenInUseAuthorization()
        case .authorizedWhenInUse:
            // окно «Всегда» iPhone показывает один раз; дальше только через настройки
            if box.bool(forKey: "askedAlways") { open() } else { box.set(true, forKey: "askedAlways"); one.requestAlwaysAuthorization() }
        case .authorizedAlways: applyAuto(); changed?()
        default: open()
        }
    }
    private func open() { if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) } }

    func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        guard m === one else { return }
        if status == .authorizedWhenInUse, wantAlways { wantAlways = false; askAlways() }
        if status != .notDetermined, !asks.isEmpty { webState == "granted" ? one.startUpdatingLocation() : fail(1) }
        applyAuto(); if track != nil { begin() }
        changed?()
    }

    // ---------- разовый запрос со страницы ----------
    func get(_ id: String, timeout: Double, _ done: @escaping (Result<CLLocation, NSError>) -> Void) {
        if webState == "denied" { return done(.failure(NSError(domain: "geo", code: 1))) }
        asks.append((id, Date().addingTimeInterval(timeout), done))
        if status == .notDetermined { one.requestWhenInUseAuthorization() } else { one.startUpdatingLocation() }
        DispatchQueue.main.asyncAfter(deadline: .now() + timeout + 0.2) { [weak self] in
            guard let s = self else { return }
            // лучше неточное место, чем никакое
            if s.asks.contains(where: { $0.id == id }) { if let l = s.one.location, -l.timestamp.timeIntervalSinceNow < 60 { s.answer(l, all: true) } else { s.fail(3) } }
        }
    }
    func watchOn(_ id: String, _ f: @escaping (CLLocation) -> Void) { watch[id] = f; if webState == "prompt" { one.requestWhenInUseAuthorization() } else { one.startUpdatingLocation() } }
    func watchOff(_ id: String) { watch[id] = nil; calm() }
    private func calm() { if asks.isEmpty && watch.isEmpty { one.stopUpdatingLocation() } }
    private func answer(_ l: CLLocation, all: Bool) { let a = asks; asks = []; a.forEach { $0.done(.success(l)) }; calm() }
    private func fail(_ c: Int) { let a = asks; asks = []; a.forEach { $0.done(.failure(NSError(domain: "geo", code: c))) }; calm() }

    func locationManager(_ m: CLLocationManager, didFailWithError e: Error) {
        if m === one, (e as? CLError)?.code == .denied { fail(1) }
    }

    func locationManager(_ m: CLLocationManager, didUpdateLocations ls: [CLLocation]) {
        guard let l = ls.last, l.horizontalAccuracy >= 0 else { return }
        if m === one {
            watch.values.forEach { $0(l) }
            if !asks.isEmpty, -l.timestamp.timeIntervalSinceNow < 15, l.horizontalAccuracy <= 65 { answer(l, all: true) }
        } else if m === live { step(l) }
    }

    // ---------- смена: место видит руководитель ----------
    func startTracking(_ cfg: [String: Any]) {
        let new = track?["cid"] as? String != cfg["cid"] as? String
        track = cfg; save("track", cfg)
        if new { lastSent = .distantPast; box.removeObject(forKey: "outTs") }
        waiting = nil
        if let s = (cfg["start"] as? NSNumber)?.doubleValue { Shared.shift = .init(site: cfg["siteName"] as? String ?? "", start: Date(timeIntervalSince1970: s / 1000)) }
        begin()
    }
    func stopTracking(tell: Bool = true) {
        let c = track; track = nil; save("track", nil); box.removeObject(forKey: "outTs"); Shared.shift = nil
        rest()
        if tell, let c = c { Task { let a = Api(c); if let t = try? await a.token() { _ = try? await Api.call("DELETE", a.doc("loc/" + a.s("uid")), t) } } }
    }
    private func begin() {
        guard webState == "granted" else { return }
        live.desiredAccuracy = waiting != nil ? kCLLocationAccuracyBest : kCLLocationAccuracyNearestTenMeters
        live.distanceFilter = kCLDistanceFilterNone
        live.allowsBackgroundLocationUpdates = true
        live.showsBackgroundLocationIndicator = status != .authorizedAlways
        live.startUpdatingLocation()
        // если система закроет приложение, перемещение разбудит его снова
        if track != nil, status == .authorizedAlways { live.startMonitoringSignificantLocationChanges() }
        if tick == nil { tick = Timer.scheduledTimer(withTimeInterval: 20, repeats: true) { [weak self] _ in if let s = self, let l = s.live.location { s.step(l) } } }
    }
    private func rest() {
        guard track == nil, waiting == nil else { return }
        tick?.invalidate(); tick = nil
        live.stopUpdatingLocation(); live.stopMonitoringSignificantLocationChanges(); live.allowsBackgroundLocationUpdates = false
    }

    private func step(_ l: CLLocation) {
        if let c = track {
            let every = max(60, min(1800, ((c["interval"] as? NSNumber)?.doubleValue ?? 300_000) / 1000))
            guard Date().timeIntervalSince(lastSent) >= every * 0.6, -l.timestamp.timeIntervalSinceNow < 120 else { return }
            lastSent = Date(); Task { await send(c, l) }
        } else if let w = waiting {
            let d = Rules.meters(l.coordinate.latitude, l.coordinate.longitude, w.site.lat, w.site.lng)
            if d > w.site.r + min(l.horizontalAccuracy, 50) + 30 { waiting = nil; rest(); return }
            if Date().timeIntervalSince(w.since) >= Place.dwell, !busy {
                busy = true
                Task { @MainActor in
                    let r = await arrived(w.site, l, force: false)
                    busy = false
                    if r != "net" { waiting = nil; rest() } else { waiting = (w.site, Date().addingTimeInterval(20 - Place.dwell)) }
                }
            }
        }
    }
    static var dwell: TimeInterval {
        #if DEBUG
        if let s = ProcessInfo.processInfo.environment["TB_DWELL"], let v = Double(s) { return v }
        #endif
        return Rules.dwell
    }

    private func send(_ c: [String: Any], _ l: CLLocation) async {
        let a = Api(c), cid = a.s("cid"), now = Api.now
        guard let t = try? await a.token() else { return }
        // смену могли закрыть с другого телефона или руководитель
        if let (code, d) = try? await Api.call("GET", a.doc("checkins/" + cid), t), code == 404 || (code == 200 && String(decoding: d, as: UTF8.self).contains("\"outAt\"")) || now - ((c["start"] as? NSNumber)?.int64Value ?? now) > 20 * 3_600_000 {
            await MainActor.run { stopTracking(); applyAuto(); changed?() }; return
        }
        let acc = Int64(l.horizontalAccuracy)
        var out: Int64 = 0
        if let la = (c["lat"] as? NSNumber)?.doubleValue, let lo = (c["lng"] as? NSNumber)?.doubleValue,
           Rules.meters(l.coordinate.latitude, l.coordinate.longitude, la, lo) > ((c["r"] as? NSNumber)?.doubleValue ?? 100) + Double(min(acc, 50)) {
            out = Int64(box.integer(forKey: "outTs")); if out == 0 { out = now; box.set(Int(out), forKey: "outTs") }
        } else { box.removeObject(forKey: "outTs") }
        let gone: [String: Any] = out > 0 ? Api.int(out) : ["nullValue": NSNull()]
        let f: [String: Any] = ["lat": Api.dbl(l.coordinate.latitude), "lng": Api.dbl(l.coordinate.longitude), "acc": Api.int(acc), "ts": Api.int(now), "site": Api.str(a.s("siteId")), "cid": Api.str(cid), "out": gone]
        _ = try? await Api.call("PATCH", a.doc("loc/" + a.s("uid")), t, Api.json(["fields": f]))
    }

    // ---------- автоматическая смена ----------
    func setAuto(_ cfg: [String: Any]) {
        let on = ["auto", "ask"].contains(cfg["mode"] as? String ?? "")
        auto = on ? cfg : nil; save("auto", auto); applyAuto()
    }
    func applyAuto() {
        let l = auto.map(Rules.sites) ?? [], on = status == .authorizedAlways && track == nil && !l.isEmpty && CLLocationManager.isMonitoringAvailable(for: CLCircularRegion.self)
        let want = on ? Rules.nearest(l, area.location?.coordinate.latitude, area.location?.coordinate.longitude) : []
        for r in area.monitoredRegions where !want.contains(where: { "s:" + $0.id == r.identifier }) { area.stopMonitoring(for: r) }
        for s in want {
            let r = CLCircularRegion(center: .init(latitude: s.lat, longitude: s.lng), radius: min(max(s.r, 150), area.maximumRegionMonitoringDistance), identifier: "s:" + s.id)
            r.notifyOnEntry = true; r.notifyOnExit = true
            area.startMonitoring(for: r); area.requestState(for: r)
        }
        // при большом числе объектов список ближайших обновляем, когда человек переехал
        if on && l.count > want.count { area.startMonitoringSignificantLocationChanges() } else { area.stopMonitoringSignificantLocationChanges() }
        if !on, waiting != nil { waiting = nil; rest() }
    }
    func locationManager(_ m: CLLocationManager, didEnterRegion r: CLRegion) { near(r) }
    func locationManager(_ m: CLLocationManager, didDetermineState s: CLRegionState, for r: CLRegion) { if s == .inside { near(r) } }
    func locationManager(_ m: CLLocationManager, didExitRegion r: CLRegion) { if let w = waiting, "s:" + w.site.id == r.identifier { waiting = nil; rest() } }
    private func near(_ r: CLRegion) {
        guard track == nil, waiting == nil, let c = auto, let s = Rules.sites(c).first(where: { "s:" + $0.id == r.identifier }) else { return }
        if (c["open"] as? String ?? "") != "", UIApplication.shared.applicationState == .active { return }
        // уже спрашивали или начинали здесь недавно
        if let t = box.object(forKey: "did:" + s.id) as? Date, Date().timeIntervalSince(t) < 1800 { return }
        waiting = (s, Date()); begin()
    }

    /// Человек на объекте: проверяем, что смены нет, и начинаем её или предлагаем начать
    @discardableResult
    func arrived(_ s: Rules.Site, _ l: CLLocation?, force: Bool) async -> String {
        guard let c = auto else { return "off" }
        let a = Api(c), uid = a.s("uid"), now = Api.now
        do {
            let t = try await a.token()
            let (q, d) = try await Api.call("POST", a.query, t, Api.json(Rules.query(now: now)))
            guard q == 200, let rows = try JSONSerialization.jsonObject(with: d) as? [[String: Any]] else { return "net" }
            if !Rules.free(rows, uid: uid, site: s.id, now: now) { return "busy" }
            box.set(Date(), forKey: "did:" + s.id)
            if a.s("mode") == "ask", !force { Notes.ask(s); return "asked" }
            let id = UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(20)
            let la = l?.coordinate.latitude ?? s.lat, lo = l?.coordinate.longitude ?? s.lng
            let (w, _) = try await Api.call("POST", a.doc("checkins?documentId=" + id), t, Api.json(Rules.checkin(uid: uid, site: s, lat: la, lng: lo, now: now)))
            guard w == 200 else { box.removeObject(forKey: "did:" + s.id); return "net" }
            Notes.started(s, Date())
            await MainActor.run {
                startTracking(["uid": uid, "base": a.s("base"), "apiKey": a.s("apiKey"), "projectId": a.s("projectId"), "refresh": a.s("refresh"), "cid": String(id), "siteId": s.id, "siteName": s.name, "start": now, "interval": 300_000, "lat": s.lat, "lng": s.lng, "r": s.r])
                applyAuto(); changed?()
            }
            return "started"
        } catch { return "net" }
    }
    func go(_ siteId: String) async { if let c = auto, let s = Rules.sites(c).first(where: { $0.id == siteId }) { for _ in 0..<3 { if await arrived(s, live.location, force: true) != "net" { return }; try? await Task.sleep(nanoseconds: 2_000_000_000) } } }

    /// Приложение открыли или его разбудила система
    func wake() { if track != nil { begin() }; applyAuto() }
}
