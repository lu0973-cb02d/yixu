import XCTest

/// Opens every page and every game and makes a first move.
final class Walk: Screen {
    private func play(_ title: String, _ file: String, start: String, computer: Bool = false, then: () -> Void = {}) {
        tile(title); sleep(2); fresh(start)
        if computer { tap("人机练习"); sleep(1); press(["黑棋 · 先手", "红方 · 先手"]) }
        shot(file + "-1-setup")
        tap(start); sleep(4)
        shot(file + "-2-table")
        then()
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testHome() { sleep(3); shot("home-1"); app.swipeUp(); sleep(1); shot("home-2") }
    func testGomoku() { play("五子棋", "gomoku", start: "开始对局", computer: true) { stone(7, 7); sleep(4); shot("gomoku-3-move") } }
    func testXiangqi() { play("中国象棋", "xiangqi", start: "开始对局", computer: true) { piece(4, 6, to: 4, 5); sleep(4); shot("xiangqi-3-move") } }
    func testLudo() { play("飞行棋", "ludo", start: "开始对局", computer: true) { tap("掷骰子"); sleep(10); shot("ludo-3-rolled") } }
    func testBlackjack() {
        play("21点", "blackjack", start: "开局") {
            tap("加注 10"); sleep(1); tap("下注 10"); sleep(6); shot("blackjack-3-dealt")
        }
    }
    func testZhajinhua() { play("炸金花", "zhajinhua", start: "开局") { sleep(8); shot("zhajinhua-3-later") } }
    func testDoudizhu() { play("斗地主", "doudizhu", start: "开局") { sleep(6); shot("doudizhu-3-later") } }
    func testHoldem() { play("德州扑克", "holdem", start: "开局") { sleep(8); shot("holdem-3-later") } }
    func testMahjong() { play("苏州麻将", "mahjong", start: "开局") { sleep(6); shot("mahjong-3-later") } }
    func testSettings() { tap("设置，个人资料"); sleep(2); shot("settings-1"); app.swipeUp(); sleep(1); shot("settings-2") }
    func testNickname() {
        tap("设置，个人资料"); sleep(1); tap("编辑资料"); sleep(1)
        // The oldest systems are not told the field's name.
        if #available(iOS 17, *) { tap("昵称") } else { app.textViews.firstMatch.tap() }
        sleep(2); app.typeText("abc"); sleep(1); shot("nickname-1-keyboard")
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
