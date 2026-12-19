import XCTest

/// Opens every game with real touches and takes a picture of each step. Pictures go to $SHOTS on the Mac itself.
class Screen: XCTestCase {
    let app = XCUIApplication(bundleIdentifier: "com.kc.board.oss")

    override func setUp() { continueAfterFailure = false; app.launch() }

    func shot(_ name: String) {
        let folder = ProcessInfo.processInfo.environment["SHOTS"] ?? NSTemporaryDirectory()
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent(name + ".png"))
    }

    /// The first thing on screen whose spoken label contains [text], scrolling down to it if need be.
    func find(_ text: String, scroll: Bool = true) -> XCUIElement {
        let all = app.descendants(matching: .any)
        let exact = all.matching(NSPredicate(format: "label == %@", text)).firstMatch
        let match = exact.waitForExistence(timeout: 2) ? exact : all.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        if !match.waitForExistence(timeout: 15) {
            shot("missing-" + name.filter { $0.isLetter })
            print(app.debugDescription)
            XCTFail("\(text) is not on screen")
        }
        var tries = 0
        while scroll && !match.isHittable && tries < 4 { app.swipeUp(); tries += 1 }
        // A touch on a list still rolling only stops it.
        if tries > 0 { sleep(2) }
        return match
    }

    func tap(_ text: String) { find(text).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }

    func play(_ title: String, _ file: String, start: String, computer: Bool = false, then: () -> Void = {}) {
        tap(title); sleep(2)
        if computer { tap("人机练习"); sleep(1) }
        shot(file + "-1-setup")
        tap(start); sleep(4)
        shot(file + "-2-table")
        then()
        XCTAssertEqual(app.state, .runningForeground)
    }

    /// Touches the board at these places (0 to 1 from its top left corner), then waits for the computer's answer.
    func move(_ file: String, _ board: String, _ places: [CGVector]) {
        let it = find(board, scroll: false)
        for place in places { it.coordinate(withNormalizedOffset: place).tap(); sleep(1) }
        sleep(4)
        shot(file + "-3-move")
    }

}

final class Walk: Screen {
    func testHome() { sleep(3); shot("home-1"); app.swipeUp(); sleep(1); shot("home-2") }
    func testGomoku() { play("五子棋", "gomoku", start: "开始对局", computer: true) { move("gomoku", "五子棋棋盘", [CGVector(dx: 0.5, dy: 0.5)]) } }
    func testXiangqi() { play("中国象棋", "xiangqi", start: "开始对局", computer: true) { move("xiangqi", "象棋棋盘", [CGVector(dx: 0.5, dy: 0.64), CGVector(dx: 0.5, dy: 0.55)]) } }
    func testLudo() { play("飞行棋", "ludo", start: "开始对局", computer: true) { tap("掷骰子"); sleep(10); shot("ludo-3-rolled") } }
    func testBlackjack() {
        play("21点", "blackjack", start: "开局") {
            tap("加注 10"); sleep(1); tap("下注 10"); sleep(6); shot("blackjack-3-dealt")
        }
    }
    func testZhajinhua() { play("炸金花", "zhajinhua", start: "开局") { sleep(8); shot("zhajinhua-3-later") } }
    func testDoudizhu() { play("斗地主", "doudizhu", start: "开局") { sleep(6); shot("doudizhu-3-later") } }
    func testHoldem() { play("德州扑克", "holdem", start: "开局") { sleep(8); shot("holdem-3-later") } }
    func testSettings() { tap("设置，个人资料"); sleep(2); shot("settings-1"); app.swipeUp(); sleep(1); shot("settings-2") }
    func testNickname() {
        tap("设置，个人资料"); sleep(1); tap("编辑资料"); sleep(1)
        tap("昵称"); sleep(2)
        app.typeText("abc"); sleep(1); shot("nickname-1-keyboard")
        tap("保存"); sleep(1); shot("nickname-2-saved")
    }
    func testThemes() {
        tap("设置，个人资料"); sleep(1)
        for (name, file) in [("宣纸", "paper"), ("晴空", "sky"), ("游园", "play")] { tap(name); sleep(1); shot("theme-" + file) }
        tap("墨玉")
    }
    /// The iPhone's own way back: a swipe in from the left edge.
    func testSwipeBack() {
        tap("设置，个人资料"); sleep(2)
        XCTAssertTrue(find("编辑资料").exists)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.0, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)))
        sleep(2); shot("swipe-back")
        XCTAssertTrue(find("联机对局", scroll: false).exists)
    }
    func testLandscape() {
        XCUIDevice.shared.orientation = .landscapeLeft; sleep(2); shot("landscape-home")
        XCUIDevice.shared.orientation = .portrait
    }
}
