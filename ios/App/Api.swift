import Foundation

/// Запросы к базе от имени работника: те же правила доступа, что и у программы.
struct Api {
    /// В проверочной сборке адреса можно подменить местным сервером
    static var host: String? {
        #if DEBUG
        return ProcessInfo.processInfo.environment["TB_API"]
        #else
        return nil
        #endif
    }
    let cfg: [String: Any]
    init(_ c: [String: Any]) { cfg = c }
    func s(_ k: String) -> String { cfg[k] as? String ?? "" }
    var base: String { let b = s("base"); return b.hasSuffix("/") ? String(b.dropLast()) : b }

    private static var tok: (key: String, value: String, until: Date)?
    enum Fail: Error { case net, token }

    static func call(_ method: String, _ url: String, _ token: String? = nil, _ body: Data? = nil, form: Bool = false) async throws -> (Int, Data) {
        guard let u = URL(string: url) else { throw Fail.net }
        var r = URLRequest(url: u, timeoutInterval: 20)
        r.httpMethod = method
        r.setValue("https://tilebuild.web.app/", forHTTPHeaderField: "Referer")
        if let t = token { r.setValue("Bearer " + t, forHTTPHeaderField: "Authorization") }
        if let b = body { r.httpBody = b; r.setValue(form ? "application/x-www-form-urlencoded" : "application/json", forHTTPHeaderField: "Content-Type") }
        let (d, q) = try await URLSession.shared.data(for: r)
        return ((q as? HTTPURLResponse)?.statusCode ?? 0, d)
    }

    func token() async throws -> String {
        let r = s("refresh")
        if let t = Api.tok, t.key == r, t.until > Date() { return t.value }
        var ok = CharacterSet.alphanumerics; ok.insert(charactersIn: "-._~")
        let b = "grant_type=refresh_token&refresh_token=" + (r.addingPercentEncoding(withAllowedCharacters: ok) ?? "")
        let (c, d) = try await Api.call("POST", (Api.host ?? "https://securetoken.googleapis.com") + "/v1/token?key=" + s("apiKey"), nil, Data(b.utf8), form: true)
        guard c == 200, let j = try? JSONSerialization.jsonObject(with: d) as? [String: Any], let t = j["id_token"] as? String else { throw Fail.token }
        Api.tok = (r, t, Date().addingTimeInterval((Double(j["expires_in"] as? String ?? "3600") ?? 3600) - 120))
        return t
    }

    var root: String { (Api.host ?? "https://firestore.googleapis.com") + "/v1/projects/" + s("projectId") + "/databases/(default)/documents" }
    func doc(_ p: String) -> String { root + "/" + (base.isEmpty ? "" : base + "/") + p }
    var query: String { root + (base.isEmpty ? "" : "/" + base) + ":runQuery" }

    static func num(_ v: Any?) -> Int64 {
        guard let o = v as? [String: Any] else { return 0 }
        if let i = o["integerValue"] { return Int64("\(i)") ?? 0 }
        if let d = o["doubleValue"] as? Double { return Int64(d) }
        return 0
    }
    static func str(_ v: String) -> [String: Any] { ["stringValue": v] }
    static func int(_ v: Int64) -> [String: Any] { ["integerValue": String(v)] }
    static func dbl(_ v: Double) -> [String: Any] { ["doubleValue": v] }
    static func json(_ o: Any) -> Data { (try? JSONSerialization.data(withJSONObject: o)) ?? Data() }
    static var now: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}
