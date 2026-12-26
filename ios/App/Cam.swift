import UIKit
import UniformTypeIdentifiers

/// Камера iPhone как она есть: все объективы, ночной режим, зум. Для отчёта можно снять несколько фото подряд.
final class Cam: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    var finish: (([(URL, String)]) -> Void)?
    private let max: Int, video: Bool
    private var files: [(URL, String)] = []
    private weak var host: UIViewController?
    private var ended = false

    init(max: Int, video: Bool) { self.max = Swift.max(1, max); self.video = video }

    func open(from v: UIViewController) {
        host = v
        let p = UIImagePickerController()
        p.sourceType = .camera
        p.mediaTypes = video ? [UTType.image.identifier, UTType.movie.identifier] : [UTType.image.identifier]
        p.videoQuality = .typeHigh; p.videoMaximumDuration = 180
        p.delegate = self; p.modalPresentationStyle = .fullScreen
        if max > 1, !files.isEmpty { p.cameraOverlayView = pill(p) }
        v.present(p, animated: true)
    }
    /// Сколько уже снято и кнопка «Готово»
    private func pill(_ p: UIImagePickerController) -> UIView {
        let b = UIButton(type: .system); b.setTitle(Shared.t("Готово · ", "Готово · ") + "\(files.count)", for: .normal)
        b.titleLabel?.font = .systemFont(ofSize: 17, weight: .bold); b.setTitleColor(.black, for: .normal); b.backgroundColor = UIColor(named: "Accent"); b.layer.cornerRadius = 22
        let w = UIScreen.main.bounds.width; b.frame = CGRect(x: (w - 150) / 2, y: 64, width: 150, height: 44)
        b.addAction(UIAction { [weak self, weak p] _ in p?.dismiss(animated: true) { self?.end() } }, for: .touchUpInside)
        return b
    }
    private func end() { guard !ended else { return }; ended = true; finish?(files) }

    func imagePickerControllerDidCancel(_ p: UIImagePickerController) { p.dismiss(animated: true) { self.end() } }
    func imagePickerController(_ p: UIImagePickerController, didFinishPickingMediaWithInfo i: [UIImagePickerController.InfoKey: Any]) {
        let dir = FileManager.default.temporaryDirectory, n = "tb-\(Int(Date().timeIntervalSince1970 * 1000))"
        if let u = i[.mediaURL] as? URL {
            let f = dir.appendingPathComponent(n + "." + (u.pathExtension.isEmpty ? "mov" : u.pathExtension.lowercased()))
            if (try? FileManager.default.copyItem(at: u, to: f)) != nil { files.append((f, f.pathExtension == "mp4" ? "video/mp4" : "video/quicktime")) }
        } else if let m = i[.originalImage] as? UIImage, let d = Cam.fit(m).jpegData(compressionQuality: 0.92) {
            let f = dir.appendingPathComponent(n + ".jpg"); if (try? d.write(to: f)) != nil { files.append((f, "image/jpeg")) }
        }
        p.dismiss(animated: true) { if self.files.count < self.max, let h = self.host, i[.mediaURL] == nil { self.open(from: h) } else { self.end() } }
    }
    /// Поворот «запекаем» в снимок; больше 4032 точек не нужно
    static func fit(_ m: UIImage) -> UIImage {
        let k = min(1, 4032 / Swift.max(m.size.width, m.size.height)), s = CGSize(width: (m.size.width * k).rounded(), height: (m.size.height * k).rounded())
        let f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = true
        return UIGraphicsImageRenderer(size: s, format: f).image { _ in m.draw(in: CGRect(origin: .zero, size: s)) }
    }
}
