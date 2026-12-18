import XCTest

/// Opens every game with real touches and takes a picture of each step. Pictures go to $SHOTS on the Mac itself.
final class Walk: XCTestCase {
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

    func testHome() { sleep(3); shot("home-1"); app.swipeUp(); sleep(1); shot("home-2") }
    func testGomoku() { play("五子棋", "gomoku", start: "开始对局", computer: true) { move("gomoku", "五子棋棋盘", [CGVector(dx: 0.5, dy: 0.5)]) } }
    func testXiangqi() { play("中国象棋", "xiangqi", start: "开始对局", computer: true) { move("xiangqi", "象棋棋盘", [CGVector(dx: 0.5, dy: 0.64), CGVector(dx: 0.5, dy: 0.55)]) } }
    func testLudo() { play("飞行棋", "ludo", start: "开始对局", computer: true) { sleep(6); shot("ludo-3-later") } }
    func testBlackjack() { play("21点", "blackjack", start: "开局") }
    func testZhajinhua() { play("炸金花", "zhajinhua", start: "开局") }
    func testDoudizhu() { play("斗地主", "doudizhu", start: "开局") }
    func testHoldem() { play("德州扑克", "holdem", start: "开局") }
    func testSettings() { tap("设置，个人资料"); sleep(2); shot("settings-1"); app.swipeUp(); sleep(1); shot("settings-2") }
    func testLandscape() {
        XCUIDevice.shared.orientation = .landscapeLeft; sleep(2); shot("landscape-home")
        XCUIDevice.shared.orientation = .portrait
    }
}
