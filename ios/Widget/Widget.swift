import SwiftUI
import WidgetKit

struct Entry: TimelineEntry { let date: Date; let shift: Shared.Shift? }
struct Provider: TimelineProvider {
    func placeholder(in c: Context) -> Entry { Entry(date: Date(), shift: .init(site: "ЖК «Приклад»", start: Date().addingTimeInterval(-7440))) }
    func getSnapshot(in c: Context, completion d: @escaping (Entry) -> Void) { d(c.isPreview ? placeholder(in: c) : Entry(date: Date(), shift: Shared.shift)) }
    func getTimeline(in c: Context, completion d: @escaping (Timeline<Entry>) -> Void) { d(Timeline(entries: [Entry(date: Date(), shift: Shared.shift)], policy: .after(Date().addingTimeInterval(1800)))) }
}

struct ShiftView: View {
    let e: Entry
    @Environment(\.widgetFamily) var f
    @Environment(\.colorScheme) var scheme
    var ink: Color { scheme == .dark ? .white : Color(red: 0.12, green: 0.11, blue: 0.09) }
    var acc: Color { scheme == .dark ? Color(red: 0.18, green: 0.83, blue: 0.75) : Color(red: 0.06, green: 0.46, blue: 0.43) }

    var body: some View {
        if #available(iOS 16.0, *), f == .accessoryRectangular { lock } else { home }
    }
    var lock: some View {
        VStack(alignment: .leading, spacing: 1) {
            if let s = e.shift { Text(s.start, style: .timer).font(.title2.weight(.bold)).monospacedDigit(); Text(s.site).font(.caption).lineLimit(1) }
            else { Text(Shared.t("Смены нет", "Зміни немає")).font(.headline); Text("TileBuild").font(.caption) }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }
    var home: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Circle().fill(e.shift == nil ? Color.gray.opacity(0.5) : acc).frame(width: 9, height: 9)
                Text(e.shift == nil ? Shared.t("Смены нет", "Зміни немає") : Shared.t("На смене", "На зміні")).font(.caption.weight(.semibold)).foregroundColor(e.shift == nil ? .secondary : acc)
            }
            Spacer(minLength: 0)
            if let s = e.shift {
                Text(s.start, style: .timer).font(.system(size: f == .systemSmall ? 30 : 40, weight: .heavy, design: .rounded)).monospacedDigit().minimumScaleFactor(0.6).lineLimit(1).foregroundColor(ink)
                Text(s.site).font(.subheadline.weight(.medium)).lineLimit(f == .systemSmall ? 2 : 1).foregroundColor(ink)
                Text(Shared.t("с ", "з ") + s.start.formatted(date: .omitted, time: .shortened)).font(.caption2).foregroundColor(.secondary)
            } else { Text(Shared.t("Хорошего дня!", "Гарного дня!")).font(.title3.weight(.bold)).foregroundColor(ink); Text(Shared.t("Откройте, чтобы начать", "Відкрийте, щоб почати")).font(.caption).foregroundColor(.secondary) }
        }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}
extension View {
    @ViewBuilder func back() -> some View {
        if #available(iOS 17.0, *) { containerBackground(for: .widget) { Bg() } } else { padding().background(Bg()) }
    }
}
struct Bg: View { @Environment(\.colorScheme) var s; var body: some View { s == .dark ? Color(red: 0.08, green: 0.086, blue: 0.09) : Color(red: 1, green: 0.992, blue: 0.976) } }

@main
struct ShiftWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "shift", provider: Provider()) { ShiftView(e: $0).back() }
            .configurationDisplayName("TileBuild").description(Shared.t("Моя смена: сколько идёт и где", "Моя зміна: скільки триває і де"))
            .supportedFamilies(fam)
    }
    var fam: [WidgetFamily] { if #available(iOS 16.0, *) { return [.systemSmall, .systemMedium, .accessoryRectangular] } else { return [.systemSmall, .systemMedium] } }
}
