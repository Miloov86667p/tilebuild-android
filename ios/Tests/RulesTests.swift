import XCTest
@testable import TileBuild

final class RulesTests: XCTestCase {
    let now: Int64 = 1_800_000_000_000
    func row(_ u: String, _ s: String, _ out: Int64?) -> [String: Any] { var f: [String: Any] = ["uid": Api.str(u), "siteId": Api.str(s)]; if let o = out { f["outAt"] = Api.int(o) }; return ["document": ["fields": f]] }
    let A = Rules.Site(id: "a", name: "A", lat: 50.45, lng: 30.52, r: 200), B = Rules.Site(id: "b", name: "B", lat: 50.46, lng: 30.60, r: 200)

    func testFree() {
        XCTAssertTrue(Rules.free([], uid: "me", site: "a", now: now))
        XCTAssertTrue(Rules.free([["readTime": "x"]], uid: "me", site: "a", now: now))
        XCTAssertTrue(Rules.free([row("other", "a", nil)], uid: "me", site: "a", now: now), "чужая открытая смена не мешает")
        XCTAssertFalse(Rules.free([row("me", "b", nil)], uid: "me", site: "a", now: now), "своя уже идёт")
        XCTAssertFalse(Rules.free([row("me", "a", now - 600_000)], uid: "me", site: "a", now: now), "только что закончил здесь")
        XCTAssertTrue(Rules.free([row("me", "a", now - 2_400_000)], uid: "me", site: "a", now: now))
        XCTAssertTrue(Rules.free([row("me", "b", now - 600_000)], uid: "me", site: "a", now: now))
    }
    func testInside() {
        XCTAssertEqual(Rules.inside([A, B], 50.4505, 30.5201, 10), A)
        XCTAssertNil(Rules.inside([A, B], 50.48, 30.52, 10))
        XCTAssertNil(Rules.inside([A], 50.4540, 30.52, 5000), "плохая точность не растягивает объект")
    }
    func testNearest() {
        let l = (0..<40).map { Rules.Site(id: "\($0)", name: "", lat: 50 + Double($0) * 0.01, lng: 30, r: 150) }
        XCTAssertEqual(Rules.nearest(l, 50.4, 30).count, 18); XCTAssertEqual(Rules.nearest(l, 50.4, 30).first?.id, "40".isEmpty ? "" : "39"); XCTAssertEqual(Rules.nearest(l, nil, nil).first?.id, "0")
    }
    func testCheckinFitsBaseRules() {
        let f = Rules.checkin(uid: "me", site: A, lat: 50.45, lng: 30.52, now: now)["fields"] as! [String: Any]
        for k in ["outAt", "cont", "manual", "by", "outManual", "outBy", "edBy", "removedBy"] { XCTAssertNil(f[k]) }
        XCTAssertEqual(Api.num(f["ts"]), now); XCTAssertEqual(Api.num(f["auto"]), 1)
    }
    func testConfig() {
        let s = Rules.sites(["sites": [["id": "a", "n": "A", "a": 50.0, "o": 30.0, "r": 40], ["id": "", "a": 1, "o": 1], ["id": "c", "a": 50.1, "o": 30.1]]])
        XCTAssertEqual(s.map(\.id), ["a", "c"]); XCTAssertEqual(s[0].r, 100); XCTAssertEqual(s[1].r, 150)
        XCTAssertEqual(Api(["base": "b/q1/", "projectId": "p"]).doc("loc/me").components(separatedBy: "documents/").last, "b/q1/loc/me")
        XCTAssertTrue(Api(["base": "", "projectId": "p"]).query.hasSuffix("/documents:runQuery")); XCTAssertTrue(Api(["base": "b/q1/", "projectId": "p"]).query.hasSuffix("/documents/b/q1:runQuery"))
    }
    func testPhoto() {
        let m = UIGraphicsImageRenderer(size: CGSize(width: 100, height: 50)).image { $0.fill(CGRect(x: 0, y: 0, width: 100, height: 50)) }
        XCTAssertEqual(Cam.fit(m).size, CGSize(width: 100, height: 50))
    }
}
