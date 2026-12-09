import XCTest

/// LIVE test against https://jsonplaceholder.typicode.com on the simulator: taps every request,
/// checks the status line the app shows, and saves screenshots + measured numbers.
final class LiveAPIUITests: XCTestCase {

    private let app = XCUIApplication()
    private var outDir: URL? { ProcessInfo.processInfo.environment["SCREENSHOT_DIR"].map { URL(fileURLWithPath: $0) } }
    private var log = ""

    override func setUp() { continueAfterFailure = false }

    private func values(_ text: String) -> [String: String] {
        guard let open = text.range(of: "[call|", options: .backwards), let close = text.range(of: "]", options: .backwards) else { return [:] }
        var out: [String: String] = [:]
        for part in text[open.upperBound..<close.lowerBound].split(separator: "|") {
            let kv = part.split(separator: "=", maxSplits: 1)
            if kv.count == 2 { out[String(kv[0])] = String(kv[1]) }
        }
        return out
    }

    private func run(_ id: String, endpoint: String, shot: String) -> [String: String] {
        for _ in 0..<3 { app.scrollViews["scroll"].swipeDown() }
        var tries = 0
        while !app.buttons[id].isHittable && tries < 3 { app.scrollViews["scroll"].swipeUp(); tries += 1 }
        app.buttons[id].tap()
        let status = app.staticTexts["status"]
        expectation(for: NSPredicate(format: "label CONTAINS %@", "[call|endpoint=\(endpoint)|"), evaluatedWith: status)
        waitForExpectations(timeout: 30)
        app.scrollViews["scroll"].swipeUp()
        sleep(1)
        let s = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: s); a.name = shot; a.lifetime = .keepAlways; add(a)
        if let dir = outDir { try? s.pngRepresentation.write(to: dir.appendingPathComponent("\(shot).png")) }
        let v = values(status.label)
        let timing = status.label.components(separatedBy: "\n").first { $0.contains("→ HTTP") } ?? ""
        log += "\(endpoint.padding(toLength: 20, withPad: " ", startingAt: 0)) \(timing.trimmingCharacters(in: .whitespaces)) | items=\(v["items"] ?? "") | error=\(v["error"] ?? "") | first=\(v["first"] ?? "") | thread=\(v["thread"] ?? "")\n"
        return v
    }

    func testLiveRequests() {
        app.launch()
        XCTAssertTrue(app.buttons["getPosts"].waitForExistence(timeout: 15))

        let posts = run("getPosts", endpoint: "GET /posts", shot: "1_get_posts")
        XCTAssertEqual(posts["code"], "200")
        XCTAssertEqual(posts["items"], "10")
        XCTAssertEqual(posts["thread"], "main")

        let post = run("getPost", endpoint: "GET /posts/1", shot: "2_get_post_1")
        XCTAssertEqual(post["code"], "200")
        XCTAssertTrue(post["first"]?.hasPrefix("#1 ") == true)

        let users = run("getUsers", endpoint: "GET /users", shot: "3_get_users")
        XCTAssertEqual(users["code"], "200")
        XCTAssertEqual(users["items"], "10")

        let created = run("post", endpoint: "POST /posts", shot: "4_post_create")
        XCTAssertEqual(created["code"], "201")
        XCTAssertEqual(created["first"], "Created: id 101")

        let missing = run("getMissing", endpoint: "GET /posts/99999", shot: "5_get_404")
        XCTAssertEqual(missing["code"], "404")
        XCTAssertEqual(missing["error"], "http")

        if let dir = outDir { try? log.write(to: dir.appendingPathComponent("network-results-ios.txt"), atomically: true, encoding: .utf8) }
    }
}
