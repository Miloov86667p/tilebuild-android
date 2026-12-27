import AVFoundation
import CoreLocation
import Network
import Photos
import SafariServices
import UIKit
import WebKit

/// Экран программы и мост к возможностям iPhone: место, камера, галерея, уведомления, виджет.
final class WebVC: UIViewController, WKScriptMessageHandler, WKUIDelegate, WKNavigationDelegate {
    static let site: URL = {
        #if DEBUG
        if let s = ProcessInfo.processInfo.environment["TB_SITE"], let u = URL(string: s) { return u }
        #endif
        return URL(string: "https://tilebuild.web.app/")!
    }()
    private var web: WKWebView!
    private let off = OffView()
    private let net = NWPathMonitor()
    private var bg = UIColor(named: "LaunchBg") ?? .black
    private var light = false
    private var cam: Cam?
    private let tap = UIImpactFeedbackGenerator(style: .light), hold = UIImpactFeedbackGenerator(style: .medium), done = UINotificationFeedbackGenerator()

    override var preferredStatusBarStyle: UIStatusBarStyle { light ? .darkContent : .lightContent }

    override func viewDidLoad() {
        super.viewDidLoad()
        let c = WKWebViewConfiguration()
        c.allowsInlineMediaPlayback = true
        c.mediaTypesRequiringUserActionForPlayback = []
        c.applicationNameForUserAgent = "TileBuildApp/" + (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1")
        c.limitsNavigationsToAppBoundDomains = WebVC.site.host == "tilebuild.web.app"   // включает работу без связи
        c.userContentController.addUserScript(WKUserScript(source: bridge(), injectionTime: .atDocumentStart, forMainFrameOnly: true))
        c.userContentController.add(Weak(self), name: "tb")
        web = WKWebView(frame: .zero, configuration: c)
        web.uiDelegate = self; web.navigationDelegate = self
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.scrollView.bounces = false
        web.allowsBackForwardNavigationGestures = false
        web.allowsLinkPreview = false
        web.isOpaque = false
        #if DEBUG
        if #available(iOS 16.4, *) { web.isInspectable = true }
        #endif
        for v in [web!, off] { v.translatesAutoresizingMaskIntoConstraints = false; view.addSubview(v); NSLayoutConstraint.activate([v.leadingAnchor.constraint(equalTo: view.leadingAnchor), v.trailingAnchor.constraint(equalTo: view.trailingAnchor), v.topAnchor.constraint(equalTo: view.topAnchor), v.bottomAnchor.constraint(equalTo: view.bottomAnchor)]) }
        light = traitCollection.userInterfaceStyle != .dark
        off.isHidden = true; off.again = { [weak self] in self?.load() }
        paint()
        Place.me.changed = { [weak self] in DispatchQueue.main.async { self?.sync(); self?.js("window.__auto&&__auto()") } }
        Notes.me.changed = { [weak self] in self?.sync() }
        net.pathUpdateHandler = { [weak self] p in if p.status == .satisfied { DispatchQueue.main.async { if self?.off.isHidden == false { self?.load() } } } }
        net.start(queue: .global())
        load()
    }
    private var tries = 0
    private func load() {
        off.busy(true); tries += 1; let n = tries
        // сервер молчит: не держим пустой экран
        DispatchQueue.main.asyncAfter(deadline: .now() + 9) { [weak self] in guard let s = self, s.tries == n, !s.shown else { return }; s.lost(); s.off.busy(true) }
        web.load(URLRequest(url: WebVC.site, cachePolicy: .useProtocolCachePolicy, timeoutInterval: 25))
    }
    private var shown = false
    private func lost() { off.paint(bg, dark: !light); off.isHidden = false; off.busy(false) }
    private func paint() { view.backgroundColor = bg; web.backgroundColor = bg; web.scrollView.backgroundColor = bg; setNeedsStatusBarAppearanceUpdate() }

    func js(_ s: String) { web?.evaluateJavaScript(s, completionHandler: nil) }
    private func q(_ s: String) -> String { String(decoding: (try? JSONSerialization.data(withJSONObject: [s])) ?? Data("[\"\"]".utf8), as: UTF8.self).dropFirst().dropLast().description }

    // ---------- мост ----------
    private var state: [String: Any] {
        ["push": Notes.token, "pushState": Notes.state, "auto": Place.me.autoState, "track": Place.me.track != nil, "geo": Place.me.webState, "v": Int(Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1") ?? 1, "dev": isDev]
    }
    private var isDev: Bool {
        #if DEBUG
        return true
        #else
        return false
        #endif
    }
    func sync() { js("window.__tb&&Object.assign(window.__tb," + String(decoding: Api.json(state), as: UTF8.self) + ")") }
    func push() { sync(); js("window.tbPush&&tbPush(" + q(Notes.token) + ")") }

    private func bridge() -> String {
        """
        (function(){if(window.TBBridge)return;var S=window.__tb=\(String(decoding: Api.json(state), as: UTF8.self));
        var p=function(m,a){try{webkit.messageHandlers.tb.postMessage({m:m,a:a||[]})}catch(e){}};
        window.TBBridge={ios:1,dev:function(){return !!S.dev},appVersion:function(){return S.v},pushToken:function(){return S.pushState==='on'?S.push||'':''},pushState:function(){return S.pushState},pushAsk:function(){p('pushAsk')},
        startTracking:function(c){S.track=true;p('track',[c])},stopTracking:function(){S.track=false;p('untrack')},trackingOn:function(){return !!S.track},
        autoShift:function(c){p('auto',[c])},autoState:function(){return S.auto},autoAsk:function(){p('autoAsk')},
        haptic:function(k){p('haptic',[k||'tap'])},bar:function(c,l){p('bar',[c,!!l])},theme:function(t){p('theme',[t])},
        camera:function(i,c){p('camera',[i,c])},save:function(i,s,n){p('save',[i,s,n])},share:function(s,n,t){p('share',[s||'',n||'',t||''])},
        saveAuth:function(){},clearAuth:function(){S.track=false;p('clear')}};
        var cb={},n=0,geo={getCurrentPosition:function(ok,no,o){var i='g'+(++n);cb[i]=[ok,no];p('geo',[i,(o&&o.timeout)||20000])},
        watchPosition:function(ok,no){var i=++n;cb['w'+i]=[ok,no];p('watch',['w'+i]);return i},clearWatch:function(i){delete cb['w'+i];p('unwatch',['w'+i])}};
        window.__geo=function(i,r){var c=cb[i];if(!c)return;if(i[0]==='g')delete cb[i];if(r.code){c[1]&&c[1](r)}else c[0]({coords:r,timestamp:r.t})};
        var def=function(o,k,v){try{Object.defineProperty(o,k,{value:v,configurable:true})}catch(e){}};
        def(navigator,'geolocation',geo);def(navigator,'standalone',true);
        var P=navigator.permissions,Q=P&&P.query?P.query.bind(P):null,qq=function(d){return d&&d.name==='geolocation'?Promise.resolve({state:S.geo}):Q?Q(d):Promise.reject(new Error('no'))};
        if(P)def(P,'query',qq);else def(navigator,'permissions',{query:qq});
        })();
        """
    }

    func userContentController(_ u: WKUserContentController, didReceive m: WKScriptMessage) {
        guard m.frameInfo.isMainFrame, m.frameInfo.securityOrigin.host == WebVC.site.host, let b = m.body as? [String: Any], let k = b["m"] as? String else { return }
        let a = b["a"] as? [Any] ?? [], s = { (i: Int) -> String in i < a.count ? (a[i] as? String ?? "") : "" }
        func obj(_ i: Int) -> [String: Any]? { try? JSONSerialization.jsonObject(with: Data(s(i).utf8)) as? [String: Any] }
        switch k {
        case "geo":
            let id = s(0), t = min(60, max(3, ((a.count > 1 ? a[1] as? NSNumber : nil)?.doubleValue ?? 20000) / 1000))
            Place.me.get(id, timeout: t) { [weak self] r in
                switch r {
                case .success(let l): self?.sync(); self?.fix(id, l)
                case .failure(let e): self?.sync(); self?.js("window.__geo&&__geo(\(self!.q(id)),{code:\(e.code),message:'geo'})")
                }
            }
        case "watch": let id = s(0); Place.me.watchOn(id) { [weak self] l in self?.fix(id, l) }
        case "unwatch": Place.me.watchOff(s(0))
        case "track": if let c = obj(0) { Place.me.startTracking(c) }
        case "untrack": Place.me.stopTracking(); Place.me.applyAuto()
        case "auto": if let c = obj(0) { if let l = c["lang"] as? String { Shared.lang = l }; Place.me.setAuto(c) }
        case "autoAsk": Place.me.askAlways()
        case "clear": Place.me.stopTracking(tell: false); Place.me.setAuto([:])
        case "pushAsk": Notes.me.ask()
        case "haptic": switch s(0) { case "long": hold.impactOccurred(); case "ok": done.notificationOccurred(.success); default: tap.impactOccurred() }
        case "bar": if let c = UIColor(hex: s(0)) { bg = c; light = (a.count > 1 ? a[1] as? Bool : nil) ?? false; paint() }
        case "theme": let st: UIUserInterfaceStyle = s(0) == "dark" ? .dark : s(0) == "light" ? .light : .unspecified; view.window?.overrideUserInterfaceStyle = st
        case "camera": openCam(s(0), obj(1) ?? [:])
        case "save": save(s(0), s(1), s(2))
        case "share": share(s(0), s(1), s(2))
        default: break
        }
    }
    private func fix(_ id: String, _ l: CLLocation) {
        js("window.__geo&&__geo(\(q(id)),{latitude:\(l.coordinate.latitude),longitude:\(l.coordinate.longitude),accuracy:\(l.horizontalAccuracy),altitude:null,altitudeAccuracy:null,heading:null,speed:null,t:\(Int64(l.timestamp.timeIntervalSince1970 * 1000))})")
    }

    // ---------- камера ----------
    private func openCam(_ id: String, _ c: [String: Any]) {
        let fail = { [weak self] in self?.js("window.__cam&&__cam(\(self!.q(id)),'{\"err\":\"open\"}')") }
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else { fail(); return }
        AVCaptureDevice.requestAccess(for: .video) { ok in DispatchQueue.main.async { [weak self] in
            guard let me = self, ok else { fail(); return }
            let k = Cam(max: (c["multi"] as? Bool ?? false) ? (c["max"] as? NSNumber)?.intValue ?? 1 : 1, video: c["video"] as? Bool ?? false)
            me.cam = k
            k.finish = { [weak self] files in Task { @MainActor in await self?.give(id, files); self?.cam = nil } }
            k.open(from: me)
        } }
    }
    /// Снимки передаются странице кусками, чтобы не занимать память целиком
    private func give(_ id: String, _ files: [(URL, String)]) async {
        if files.isEmpty { js("window.__cam&&__cam(\(q(id)),'')"); return }
        var l: [[String: String]] = []
        for (u, t) in files {
            guard let h = try? FileHandle(forReadingFrom: u) else { continue }
            let n = u.lastPathComponent, size = ((try? FileManager.default.attributesOfItem(atPath: u.path)[.size]) as? NSNumber)?.intValue ?? 0
            var pos = 0
            while let d = try? h.read(upToCount: 1_500_000), !d.isEmpty { pos += d.count; _ = try? await web.callAsyncJavaScript("window.__camPut(n,t,b,e)", arguments: ["n": n, "t": t, "b": d.base64EncodedString(), "e": pos >= size], contentWorld: .page) }
            try? h.close(); try? FileManager.default.removeItem(at: u)
            l.append(["n": n, "t": t])
        }
        js("window.__cam&&__cam(\(q(id)),\(q(String(decoding: Api.json(["f": l]), as: UTF8.self))))")
    }

    // ---------- галерея и «поделиться» ----------
    private func fetch(_ src: String, _ name: String) async throws -> (URL, String) {
        var data: Data, mime: String
        if src.hasPrefix("data:"), let i = src.firstIndex(of: ",") {
            mime = String(src[src.index(src.startIndex, offsetBy: 5)..<i]).components(separatedBy: ";")[0]
            guard let d = Data(base64Encoded: String(src[src.index(after: i)...])) else { throw Api.Fail.net }; data = d
        } else {
            guard let u = URL(string: src), u.scheme == "https" else { throw Api.Fail.net }
            let (d, r) = try await URLSession.shared.data(from: u); guard (r as? HTTPURLResponse)?.statusCode == 200 else { throw Api.Fail.net }
            data = d; mime = r.mimeType ?? "application/octet-stream"
        }
        var n = name.components(separatedBy: CharacterSet(charactersIn: "\\/:*?\"<>|")).joined(separator: "_"); if n.isEmpty { n = "TileBuild" }
        if !n.contains(".") { n += mime.hasPrefix("image/") ? ".jpg" : mime.hasPrefix("video/") ? ".mp4" : ".bin" }
        let f = FileManager.default.temporaryDirectory.appendingPathComponent(n); try data.write(to: f); return (f, mime)
    }
    private func save(_ id: String, _ src: String, _ name: String) {
        Task { @MainActor in
            var ok = false
            do {
                let (f, m) = try await fetch(src, name)
                if m.hasPrefix("image/") || m.hasPrefix("video/") {
                    guard await PHPhotoLibrary.requestAuthorization(for: .addOnly) != .denied else { throw Api.Fail.net }
                    try await PHPhotoLibrary.shared().performChanges { if m.hasPrefix("image/") { PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: f) } else { PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: f) } }
                    try? FileManager.default.removeItem(at: f); ok = true
                } else { sheet([f]); ok = true }
            } catch {}
            js("window.__saved&&__saved(\(q(id)),\(ok))")
        }
    }
    private func share(_ src: String, _ name: String, _ text: String) {
        Task { @MainActor in
            var l: [Any] = []
            if !src.isEmpty { guard let (f, _) = try? await fetch(src, name) else { js("window.__saved&&__saved('share',false)"); return }; l.append(f) }
            if !text.isEmpty { l.append(text) }
            sheet(l)
        }
    }
    private func sheet(_ l: [Any]) {
        guard !l.isEmpty else { return }
        let v = UIActivityViewController(activityItems: l, applicationActivities: nil)
        v.popoverPresentationController?.sourceView = view; v.popoverPresentationController?.sourceRect = CGRect(x: view.bounds.midX, y: view.bounds.maxY - 80, width: 1, height: 1)
        present(v, animated: true)
    }

    // ---------- страница ----------
    func webView(_ w: WKWebView, didCommit n: WKNavigation!) { shown = true; off.isHidden = true }
    func webView(_ w: WKWebView, didFinish n: WKNavigation!) { off.isHidden = true; off.busy(false); sync() }
    func webView(_ w: WKWebView, didFailProvisionalNavigation n: WKNavigation!, withError e: Error) { bad(e) }
    func webView(_ w: WKWebView, didFail n: WKNavigation!, withError e: Error) { bad(e) }
    private func bad(_ e: Error) { if (e as NSError).code == NSURLErrorCancelled { return }; lost() }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { shown = false; load() }

    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler d: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let u = a.request.url else { return d(.cancel) }
        if a.targetFrame?.isMainFrame == false || u.scheme == "about" || u.scheme == "blob" { return d(.allow) }
        if u.host == WebVC.site.host, a.targetFrame != nil, u.path == "/" || u.path == "/index.html" || u.path == WebVC.site.path { return d(.allow) }
        d(.cancel); go(u)
    }
    func webView(_ w: WKWebView, createWebViewWith c: WKWebViewConfiguration, for a: WKNavigationAction, windowFeatures f: WKWindowFeatures) -> WKWebView? { if let u = a.request.url { go(u) }; return nil }
    private func go(_ u: URL) {
        if u.host == WebVC.site.host, u.scheme == "https" { let s = SFSafariViewController(url: u); s.preferredControlTintColor = UIColor(named: "Accent"); present(s, animated: true) } else if ["https", "http", "tel", "mailto", "sms", "maps"].contains(u.scheme ?? "") { UIApplication.shared.open(u) }
    }
    @available(iOS 15.0, *)
    func webView(_ w: WKWebView, requestMediaCapturePermissionFor o: WKSecurityOrigin, initiatedByFrame f: WKFrameInfo, type: WKMediaCaptureType, decisionHandler d: @escaping (WKPermissionDecision) -> Void) { d(o.host == WebVC.site.host ? .grant : .deny) }

    func webView(_ w: WKWebView, runJavaScriptAlertPanelWithMessage m: String, initiatedByFrame f: WKFrameInfo, completionHandler d: @escaping () -> Void) { box(m, nil, [("OK", .default, { _ in d() })]) }
    func webView(_ w: WKWebView, runJavaScriptConfirmPanelWithMessage m: String, initiatedByFrame f: WKFrameInfo, completionHandler d: @escaping (Bool) -> Void) { box(m, nil, [(Shared.t("Отмена", "Скасувати"), .cancel, { _ in d(false) }), ("OK", .default, { _ in d(true) })]) }
    func webView(_ w: WKWebView, runJavaScriptTextInputPanelWithPrompt m: String, defaultText t: String?, initiatedByFrame f: WKFrameInfo, completionHandler d: @escaping (String?) -> Void) { box(m, t ?? "", [(Shared.t("Отмена", "Скасувати"), .cancel, { _ in d(nil) }), ("OK", .default, { d($0) })]) }
    private func box(_ m: String, _ field: String?, _ b: [(String, UIAlertAction.Style, (String?) -> Void)]) {
        let a = UIAlertController(title: nil, message: m, preferredStyle: .alert)
        if let t = field { a.addTextField { $0.text = t } }
        b.forEach { x in a.addAction(UIAlertAction(title: x.0, style: x.1) { [weak a] _ in x.2(a?.textFields?.first?.text) }) }
        (presentedViewController ?? self).present(a, animated: true)
    }
}

/// Чтобы страница не удерживала экран в памяти
private final class Weak: NSObject, WKScriptMessageHandler {
    weak var to: WebVC?
    init(_ t: WebVC) { to = t }
    func userContentController(_ u: WKUserContentController, didReceive m: WKScriptMessage) { to?.userContentController(u, didReceive: m) }
}

/// Нет связи при первом запуске
final class OffView: UIView {
    var again: (() -> Void)?
    private let t = UILabel(), s = UILabel(), b = UIButton(type: .system), spin = UIActivityIndicatorView(style: .medium), logo = UIImageView(image: UIImage(named: "LaunchLogo"))
    override init(frame: CGRect) {
        super.init(frame: frame)
        t.text = Shared.t("Нет связи", "Немає зв’язку"); t.font = .systemFont(ofSize: 24, weight: .bold)
        s.text = Shared.t("Проверьте интернет. Программа откроется сама, как только он появится.", "Перевірте інтернет. Програма відкриється сама, щойно він з’явиться."); s.font = .systemFont(ofSize: 16); s.numberOfLines = 0; s.textAlignment = .center
        b.setTitle(Shared.t("Повторить", "Повторити"), for: .normal); b.titleLabel?.font = .systemFont(ofSize: 17, weight: .semibold); b.backgroundColor = UIColor(named: "Accent"); b.setTitleColor(UIColor(red: 0.02, green: 0.16, blue: 0.15, alpha: 1), for: .normal); b.layer.cornerRadius = 26; b.addAction(UIAction { [weak self] _ in self?.again?() }, for: .touchUpInside)
        logo.contentMode = .scaleAspectFit
        let v = UIStackView(arrangedSubviews: [logo, t, s, b, spin]); v.axis = .vertical; v.alignment = .center; v.spacing = 14; v.setCustomSpacing(26, after: logo); v.setCustomSpacing(26, after: s); v.translatesAutoresizingMaskIntoConstraints = false; addSubview(v)
        NSLayoutConstraint.activate([v.centerYAnchor.constraint(equalTo: centerYAnchor), v.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 36), v.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -36), b.heightAnchor.constraint(equalToConstant: 52), b.widthAnchor.constraint(greaterThanOrEqualToConstant: 220), logo.heightAnchor.constraint(equalToConstant: 92)])
    }
    required init?(coder: NSCoder) { fatalError() }
    func busy(_ on: Bool) { on ? spin.startAnimating() : spin.stopAnimating(); b.isEnabled = !on }
    func paint(_ c: UIColor, dark: Bool) { backgroundColor = c; overrideUserInterfaceStyle = dark ? .dark : .light; t.textColor = .label; s.textColor = .secondaryLabel }
}

extension UIColor {
    convenience init?(hex: String) {
        let h = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
        guard h.count == 6, let v = UInt32(h, radix: 16) else { return nil }
        self.init(red: CGFloat(v >> 16 & 255) / 255, green: CGFloat(v >> 8 & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: 1)
    }
}
