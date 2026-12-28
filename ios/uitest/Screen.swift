import UIKit
import XCTest

/// Touches the app and takes pictures. Pictures go to $SHOTS on the Mac itself.
class Screen: XCTestCase {
    let env = ProcessInfo.processInfo.environment
    lazy var app = XCUIApplication(bundleIdentifier: env["APP_ID"] ?? Edition.id)

    override func setUp() {
        continueAfterFailure = false
        app.launch()
        if odd(app) { compare() }
    }

    override func tearDown() {
        XCUIDevice.shared.orientation = .portrait
        super.tearDown()
    }

    /// Every failure leaves a picture of the moment and the words that were on screen.
    override func record(_ issue: XCTIssue) {
        shot("failed-" + name.filter { $0.isLetter || $0.isNumber })
        let words: [String] = now().map { (t: Thing) -> String in t.enabled ? t.label : "(\(t.label))" }
        let line: String = words.joined(separator: " | ")
        print("ON SCREEN: " + line.replacingOccurrences(of: "\n", with: " "))
        super.record(issue)
    }

    /// Now and then an app opens with its window a third (on an iPad half) of the size, all black.
    func odd(_ a: XCUIApplication) -> Bool {
        let window = a.windows.firstMatch
        _ = window.waitForExistence(timeout: 20)
        sleep(1)
        let screen = XCUIScreen.main.screenshot().image.size, frame = window.frame
        return min(frame.width, frame.height) < 0.7 * min(screen.width, screen.height)
    }
    /// Is it this app or the simulator? Apple's own app, opened the same way, tells. Kept in notes.txt, which later tests do not overwrite.
    func compare() {
        func say(_ text: String) { print(text); note(text) }
        say("ODD our window \(app.windows.firstMatch.frame) on a screen of \(XCUIScreen.main.screenshot().image.size)"); shot("odd-1-ours")
        sleep(10); say("ODD ours later \(app.windows.firstMatch.frame)")
        let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences")
        settings.launch(); sleep(3); say("ODD Apple's Settings \(settings.windows.firstMatch.frame)"); shot("odd-2-settings")
        settings.launch(); sleep(3); say("ODD Apple's Settings again \(settings.windows.firstMatch.frame)")
        app.activate(); sleep(3); say("ODD ours brought back \(app.windows.firstMatch.frame)"); shot("odd-3-ours-back")
        app.launch(); sleep(3); say("ODD ours opened again \(app.windows.firstMatch.frame)"); shot("odd-4-ours-again")
    }

    // ---------------------------------------------------------------- what goes to the Mac

    private func file(_ name: String) -> URL { URL(fileURLWithPath: env["SHOTS"] ?? NSTemporaryDirectory()).appendingPathComponent(name) }

    func shot(_ name: String) { try? XCUIScreen.main.screenshot().pngRepresentation.write(to: file(name + ".png")) }

    /// One line, with the time, in notes.txt.
    func note(_ text: String) {
        let line = Data("\(Int(Date().timeIntervalSince1970)) \(text)\n".utf8), notes = file("notes.txt")
        if let old = try? FileHandle(forWritingTo: notes) { old.seekToEndOfFile(); old.write(line); old.closeFile() } else { try? line.write(to: notes) }
    }

    /// Puts [text] on the phone's clipboard from outside; an app that is not in front may not on newer systems.
    func clip(_ text: String) {
        let at = file("clip"); try? text.write(to: at, atomically: true, encoding: .utf8)
        if !until(20, { !FileManager.default.fileExists(atPath: at.path) }) { note("CLIP by the test itself"); UIPasteboard.general.string = text }
    }

    /// Opens the app with this game against the computer lying where it keeps an unfinished one.
    func saved(_ game: String, _ steps: String) {
        app.terminate()
        let parts = steps.split(separator: "|")
        let lines = ["table.1.\(game)\tstring\t\(steps)", "lastGame\tstring\t\(game)", "ai.\(game)\tbool\ttrue", "seat.\(game)\tint\t0",
                     "difficulty.\(game)\tint\t1", "players.\(game)\tint\t\(parts[2])", "revision.\(game)\tint\t\(parts.count - 3)",
                     "finished.\(game)\tbool\tfalse", "scored.\(game)\tbool\tfalse"]
        let at = file("settings"); try? lines.joined(separator: "\n").write(to: at, atomically: true, encoding: .utf8)
        XCTAssertTrue(until(60) { !FileManager.default.fileExists(atPath: at.path) }, "nobody put the game there")
        app.launch(); sleep(1); goOn(); sleep(3)
    }

    // ---------------------------------------------------------------- what is on screen

    struct Thing {
        let label: String, value: String, frame: CGRect, enabled: Bool, button: Bool
        var centre: CGPoint { CGPoint(x: frame.midX, y: frame.midY) }
        func says(_ text: String) -> Bool { label.contains(text) || value.contains(text) }
    }

    /// Everything with a name, at one moment.
    func now() -> [Thing] {
        guard let top = try? app.snapshot() else { return [] }
        var found: [Thing] = []
        func walk(_ s: XCUIElementSnapshot) {
            let value = s.value as? String ?? ""
            if !s.label.isEmpty || !value.isEmpty {
                found.append(Thing(label: s.label, value: value, frame: s.frame, enabled: s.isEnabled, button: s.elementType == .button))
            }
            for child in s.children { walk(child) }
        }
        walk(top)
        return found
    }

    @discardableResult func until(_ seconds: TimeInterval, _ done: () -> Bool) -> Bool {
        let limit = Date().addingTimeInterval(seconds)
        repeat { if done() { return true }; usleep(300_000) } while Date() < limit
        return false
    }

    func says(_ text: String) -> Bool { now().contains { $0.says(text) } }
    func shows(_ text: String, within seconds: TimeInterval = 15) -> Bool { until(seconds) { says(text) } }
    /// Exactly these words.
    func reads(_ text: String, within seconds: TimeInterval = 20) -> Bool { until(seconds) { now().contains { $0.label == text } } }

    /// The first thing on screen whose spoken label contains [text], scrolling down to it if need be.
    func find(_ text: String, scroll: Bool = true) -> XCUIElement {
        let all = app.descendants(matching: .any)
        let exact = all.matching(NSPredicate(format: "label == %@", text)).firstMatch
        let match = exact.waitForExistence(timeout: 2) ? exact : all.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        // What lies beyond the edge of a scrolling page is not there at all until it is scrolled to.
        var looks = 0
        while !match.waitForExistence(timeout: looks == 0 ? 12 : 2) && scroll && looks < 8 { pushUp(); looks += 1 }
        if !match.exists {
            shot("missing-" + name.filter { $0.isLetter })
            print(app.debugDescription)
            XCTFail("\(text) is not on screen")
        }
        var tries = 0
        while scroll && !match.isHittable && tries < 8 { pushUp(); tries += 1 }
        // One that only just peeks in at the lower edge lies where the system waits for its own swipe.
        if tries > 0 && match.frame.midY > app.frame.maxY - 60 { pushUp() }
        // A touch on a list still rolling only stops it.
        if looks + tries > 0 {
            var last = CGRect.null
            for _ in 0..<10 { sleep(1); let now = match.frame; if now == last { break }; last = now }
        }
        return match
    }

    // ---------------------------------------------------------------- touching

    /// Scrolls on, with the finger above where a keyboard would be.
    func pushUp() {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.42)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.14)))
        sleep(1)
    }

    func tap(_ text: String) { find(text).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }

    func touch(_ p: CGPoint) {
        let screen = app.frame
        app.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: 0)).withOffset(CGVector(dx: p.x - screen.minX, dy: p.y - screen.minY)).tap()
    }

    /// The button whose label begins with [text], when it can be pressed now; the one on top when there are several.
    func ready(_ text: String, among things: [Thing]? = nil) -> Thing? {
        let screen = app.frame
        return (things ?? now()).last { $0.button && $0.enabled && $0.label.hasPrefix(text) && screen.contains($0.centre) }
    }

    /// Presses the first of [names] that can be pressed now, and says which it was.
    @discardableResult func press(_ names: [String]) -> String? {
        let things = now()
        for name in names { if let b = ready(name, among: things) { touch(b.centre); return name } }
        return nil
    }

    /// Presses what the game offers, names listed first go first, until the button [end] can be pressed.
    func keepOn(until end: String, within seconds: TimeInterval, _ names: [String]) -> Bool {
        until(seconds) {
            if ready(end) != nil { return true }
            if press(names) != nil { usleep(500_000) }
            return false
        }
    }

    /// Types into a field until the letters are in it. A new phone first lays a lesson over its keyboard, a busy one drops some.
    func type(_ text: String, into field: String) {
        guard #available(iOS 17, *) else { return typeByPlace(text, field) }
        let end = String(text.suffix(8))
        for attempt in 0..<4 {
            tap(field)
            if !until(8, { app.keyboards.firstMatch.exists }) { tap(field); until(8) { app.keyboards.firstMatch.exists } }
            sleep(1)
            for label in ["Continue", "继续"] where app.buttons[label].exists { app.buttons[label].firstMatch.tap(); sleep(1) }
            if attempt > 0 {
                for _ in 0..<6 where now().contains(where: { $0.label.hasSuffix(end) }) { app.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 40)); sleep(1) }
            }
            app.typeText(text)
            if until(10, { now().contains { $0.label == text || $0.value == text } }) { return }
            note("TYPED AGAIN: \(field)")
        }
        XCTFail("\(field) does not take the text")
    }
    /// Before iOS 17 the system is told of a field only that it is one: they are counted from the top, and the pictures show what they took.
    private func typeByPlace(_ text: String, _ field: String) {
        let one = app.textViews.element(boundBy: field.hasPrefix("证书指纹") ? 1 : 0)
        XCTAssertTrue(one.waitForExistence(timeout: 12), "no field for \(field)"); one.tap()
        if !until(8, { app.keyboards.firstMatch.exists }) { one.tap(); until(8) { app.keyboards.firstMatch.exists } }
        sleep(1)
        for label in ["Continue", "继续"] where app.buttons[label].exists { app.buttons[label].firstMatch.tap(); sleep(1) }
        app.typeText(text); sleep(1)
    }

    /// The system's own questions sit outside the app.
    func allow(_ labels: [String]) {
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for label in labels where system.buttons[label].firstMatch.waitForExistence(timeout: 4) { system.buttons[label].firstMatch.tap(); return }
    }

    /// Touches a picture on the system's own photo page, which misses touches while it is still opening. [new]: not one of
    /// the simulator's own pictures, which are from 2009 to 2018; [plain]: one of those.
    func choosePicture(new: Bool = false, plain: Bool = false) {
        let pictures = app.images.matching(NSPredicate(format: "identifier CONTAINS 'PXGGridLayout' OR label BEGINSWITH '照片' OR label BEGINSWITH 'Photo'"))
        XCTAssertTrue(pictures.firstMatch.waitForExistence(timeout: 40), "no pictures")
        for _ in 0..<6 {
            sleep(3)
            let all = pictures.allElementsBoundByIndex
            guard !all.isEmpty else { return }
            let old = ["2009", "2012", "2018"]
            let one = new || plain ? (all.first { p in old.contains { p.label.contains($0) } != new } ?? all[0]) : all[0]
            guard one.exists else { continue }
            one.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
            sleep(3)
            if !pictures.firstMatch.exists { return }
        }
        XCTFail("the photo page stays open")
    }

    // ---------------------------------------------------------------- games

    /// A game's tile on the home page. The oldest systems are told only what is on the picture of a card game's.
    func tile(_ title: String) {
        let pictures = ["21点": "黑桃 A 红桃 K", "炸金花": "红桃 A 黑桃 A", "斗地主": "大王 小王", "德州扑克": "黑桃 A 黑桃 K"]
        until(12) { !now().isEmpty && says("联机对局") }
        let things = now()
        if !things.contains(where: { $0.says(title) && !$0.label.hasPrefix("继续：") }), let picture = pictures[title], let it = things.last(where: { $0.label.replacingOccurrences(of: "\n", with: " ") == picture }) { touch(it.centre) } else { tap(title) }
    }

    /// A new game from the home page. One of that kind that is still open comes up by itself; its table offers another.
    func begin(_ title: String, _ start: String, computer: Bool = false, level: String? = nil) {
        tile(title); sleep(2); fresh(start)
        // After a finished game the sheet suggests the other side; these games are begun by this player.
        if computer { tap("人机练习"); sleep(1); press(["黑棋 · 先手", "红方 · 先手"]) }
        if let level = level { tap(level); sleep(1) }
        tap(start); sleep(3)
    }

    /// The page that sets up a new game, also where a game of an earlier test is still open.
    func fresh(_ start: String) {
        if now().contains(where: { $0.button && $0.label.hasPrefix(start) }) { return }
        if press(["另开一局", "另开一桌", "再来一局"]) == nil {
            // Not every line of a menu is a button to the system.
            press(["更多"]); sleep(1); let line = now().last { $0.label.hasPrefix("另开一桌") || $0.label.hasPrefix("另开一局") }
            XCTAssertNotNil(line, "no way to a new game"); if let line = line { touch(line.centre) }
        }
        sleep(2)
    }

    /// Closed as an app swiped away is, then back in through the home page.
    func reopen() {
        app.terminate(); sleep(1); app.launch(); sleep(1); goOn(); sleep(3)
    }
    /// The unfinished game at the top of the home page. Looked for by scrolling it would leave the screen on a small phone.
    func goOn() {
        XCTAssertTrue(shows("继续：")); find("继续", scroll: false).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    private func touch(board: String, _ x: Double, _ y: Double) {
        until(20) { now().contains { $0.label.hasPrefix(board) } }
        guard let it = now().first(where: { $0.label.hasPrefix(board) }) else { return XCTFail("no \(board)") }
        touch(CGPoint(x: it.frame.minX + it.frame.width * x, y: it.frame.minY + it.frame.height * y))
    }
    /// Columns and rows count from 0 at the top left.
    func stone(_ column: Int, _ row: Int) { touch(board: "五子棋棋盘", (0.9 + Double(column)) / 15.8, (0.9 + Double(row)) / 15.8) }
    func piece(_ column: Int, _ row: Int, to column2: Int, _ row2: Int) {
        for (c, r) in [(column, row), (column2, row2)] { touch(board: "象棋棋盘", (0.85 + Double(c)) / 9.7, (0.85 + Double(r)) / 10.7); sleep(1) }
    }
    /// The cards lying open, by name.
    func cards() -> [String] {
        now().map(\.label).filter { l in ["黑桃", "红桃", "梅花", "方块", "大王", "小王"].contains { l.hasPrefix($0) } }.sorted()
    }

    // ---------------------------------------------------------------- our own server

    /// Settings: the server on the same Mac and an account there, unless this phone has them. The app is opened anew.
    func signUp() throws {
        guard let port = env["KBOARD_TEST_PORT"], let pin = env["KBOARD_TEST_PIN"], let invite = env["KBOARD_TEST_INVITE"] else { throw XCTSkip("no server") }
        tap("设置，个人资料"); sleep(1)
        // The card on top of the page says so when there is one.
        if !now().contains(where: { $0.says("已加入 · ") || $0.says("已登录 · ") }) {
            tap("联机服务器"); sleep(1)
            type("localhost:" + port, into: "服务器地址")
            type(pin, into: "证书指纹（可选）")
            shot("online-1-server")
            tap("保存"); sleep(5); shot("online-2-saved")
            register(invite)
            shot("online-4-joined")
        }
        app.terminate(); app.launch(); sleep(2)
    }

    /// Whether the settings page says [sign], scrolling on to it: what lies below its edge is not there.
    func scrollsTo(_ sign: String, within seconds: TimeInterval = 60) -> Bool {
        until(seconds) {
            if says(sign) { return true }
            if !app.keyboards.firstMatch.exists { pushUp() }
            return false
        }
    }

    /// Dissolves the room from its page, and sees that it is gone: a room left open is gone back to by the next test.
    func endRoom() {
        // At the very edge the system keeps the first touch for its own swipe.
        pushUp(); sleep(1); tap("解散棋桌"); XCTAssertTrue(shows("解散这张棋桌", within: 8), "it does not ask")
        sleep(1); press(["解散棋桌"]); XCTAssertTrue(shows("创建棋桌"), "the room is still open")
    }

    /// Ends the table on screen, from its room page; that is asked once more.
    func dissolve() {
        press(["返回"]); sleep(2); tap("解散棋桌"); sleep(2)
        press(["解散棋桌"]); sleep(3)
    }
}
