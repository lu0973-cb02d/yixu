import XCTest

/// What a phone does to an app: puts it away, turns it round, opens links into it, leaves it lying on the table.
final class Phone: Screen {
    private let link = URL(string: "kboard://room/1234/net/0123456789abcd")!
    private let games = [("五子棋", "gomoku", "开始对局", true), ("中国象棋", "xiangqi", "开始对局", true), ("飞行棋", "ludo", "开始对局", true),
                         ("21点", "blackjack", "开局", false), ("炸金花", "zhajinhua", "开局", false), ("斗地主", "doudizhu", "开局", false), ("德州扑克", "holdem", "开局", false)]

    /// Nothing that can be pressed lies on the board or runs off the screen. Written down, to be looked at.
    private func layout(_ place: String) {
        let things = now(), screen = app.frame
        let board = things.first { $0.label.contains("棋盘，") }?.frame
        for t in things where t.button && t.frame.width > 1 {
            if let b = board, b.insetBy(dx: 4, dy: 4).intersects(t.frame) { note("LAYOUT \(place): \(t.label) lies on the board") }
            if t.frame.minX < screen.minX - 1 || t.frame.maxX > screen.maxX + 1 { note("LAYOUT \(place): \(t.label) runs off the side") }
        }
    }

    func testHomeButton() {
        begin("中国象棋", "开始对局", computer: true)
        piece(4, 6, to: 4, 5); XCTAssertTrue(reads("2 手", within: 40))
        XCUIDevice.shared.press(.home); sleep(40); app.activate(); sleep(2)
        XCTAssertTrue(reads("2 手")); shot("phone-back")
        piece(0, 6, to: 0, 5); XCTAssertTrue(reads("4 手", within: 40))
    }

    func testTurning() {
        for (title, file, start, computer) in games {
            app.terminate(); app.launch(); begin(title, start, computer: computer); sleep(2)
            layout(file); XCUIDevice.shared.orientation = .landscapeLeft; sleep(3); shot("turned-\(file)")
            XCTAssertNotNil(ready("返回"), "no way back from \(file) sideways"); layout(file + " sideways")
            XCUIDevice.shared.orientation = .portrait; sleep(2)
            XCTAssertNotNil(ready("返回"), "no way back from \(file)")
        }
    }

    /// A page that has come to rest takes the first touch; one that still creeps, though it looks still, would only stop.
    func testTouchAfterScrolling() {
        tap("设置，个人资料"); sleep(1)
        for _ in 0..<8 where !now().contains(where: { $0.label.hasPrefix("联机服务器") && $0.frame.maxY < app.frame.maxY - 60 }) { pushUp() }
        // Two to three seconds after the finger has left it, the page has long looked still.
        sleep(1)
        guard let row = now().last(where: { $0.label.hasPrefix("联机服务器") }) else { return XCTFail("no such row") }
        touch(row.centre)
        XCTAssertTrue(until(6) { says("服务器地址") || says("测试连接") }, "the first touch did nothing")
    }

    /// A real flick, the finger gone while still moving: the page glides on. When it has long looked still, a touch counts.
    func testTouchAfterFlick() {
        var silent: [Double] = []
        for (wait, choice) in [(2.6, "慢"), (4.6, "快"), (2.6, "慢"), (1.0, "快")] {
            app.terminate(); app.launch(); tap("设置，个人资料"); sleep(2)
            let screen = app.frame
            app.swipeUp(velocity: XCUIGestureVelocity(rawValue: 700))
            let left = Date()
            while Date().timeIntervalSince(left) < wait - 0.5 { usleep(50_000) }
            guard let it = now().last(where: { $0.label == choice }), screen.insetBy(dx: 0, dy: 110).contains(it.centre) else { note("TOUCH \(choice) is not in sight"); continue }
            let from = Date().timeIntervalSince(left); touch(it.centre); let to = Date().timeIntervalSince(left); sleep(1)
            let counts = app.buttons[choice].firstMatch.isSelected, what = counts ? "counts" : "does nothing"
            note(String(format: "TOUCH %.1f to %.1f s after a flick, at %.0f: ", from, to, Double(it.centre.y)) + what); shot("flick-\(wait)")
            if wait > 2 && !counts { silent.append(wait) }
        }
        XCTAssertTrue(silent.isEmpty, "touches that did nothing, seconds after a flick: \(silent)")
    }

    /// A row that only just peeks in at the lower edge: does a touch there count? Written down only.
    func testTouchAtTheEdge() {
        tap("设置，个人资料"); sleep(2)
        let screen = app.frame
        guard let y = now().last(where: { $0.label == "进阶" })?.centre.y else { return note("TOUCH no row for the edge") }
        let way = y - screen.maxY + 24
        guard way > 20, way < screen.height * 0.6 else { return note("TOUCH the row for the edge is at \(y)") }
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
        start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -way))); sleep(4)
        guard let it = now().last(where: { $0.label == "进阶" }) else { return note("TOUCH the row for the edge is gone") }
        touch(it.centre); sleep(1)
        let what = app.buttons["进阶"].firstMatch.isSelected ? "counts" : "does nothing"
        note(String(format: "TOUCH %.0f points above the lower edge: ", Double(screen.maxY - it.centre.y)) + what); shot("edge")
    }

    /// The home page while games are open; picture only.
    func testHomeWithOpenGames() {
        for title in ["德州扑克", "斗地主", "炸金花"] { begin(title, "开局"); app.terminate(); app.launch(); sleep(1) }
        sleep(2); shot("home-open-games")
    }

    func testColdLink() throws {
        guard #available(iOS 16.4, *) else { throw XCTSkip("cannot open a link here") }
        app.terminate(); sleep(1); XCUIDevice.shared.system.open(link); allow(["打开", "Open"])
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 30)); XCTAssertTrue(shows("1234")); shot("link-cold")
    }

    func testLinkInAGame() throws {
        guard #available(iOS 16.4, *) else { throw XCTSkip("cannot open a link here") }
        begin("五子棋", "开始对局", computer: true); stone(7, 7); XCTAssertTrue(reads("2 手"))
        app.open(link); XCTAssertTrue(shows("1234")); shot("link-in-a-game")
        reopen(); XCTAssertTrue(reads("2 手"))
    }

    /// Lies there while the script outside writes down what the app costs (usage.txt).
    func testRest() {
        note("REST home"); sleep(30); note("REST -")
        for (title, file, start, computer) in games {
            app.terminate(); app.launch(); begin(title, start, computer: computer); sleep(12)
            note("REST \(file)"); sleep(24); note("REST -"); shot("rest-\(file)")
        }
    }

    /// How long the strongest computer player thinks.
    func testThinking() {
        begin("中国象棋", "开始对局", computer: true, level: "进阶")
        for (i, column) in [4, 0, 8, 2, 6].enumerated() {
            piece(column, 6, to: column, 5); let from = Date()
            guard reads("\(2 * i + 2) 手", within: 40) else { return note("THINK ended after \(i) moves") }
            note(String(format: "THINK %.1f s", Date().timeIntervalSince(from)))
        }
        XCTAssertEqual(app.state, .runningForeground)
    }

    /// Letters on the pinyin keyboard, then the first word it offers for them.
    private func pinyin(_ letters: String, _ file: String) {
        for label in ["继续", "Continue"] where app.buttons[label].exists { app.buttons[label].tap(); sleep(1) }
        for letter in letters.map(String.init) {
            guard let key = [letter, letter.uppercased()].map({ app.keyboards.keys[$0] }).first(where: { $0.exists }) else {
                print(app.keyboards.debugDescription); shot("pinyin-no-keys"); return XCTFail("no key \(letter)")
            }
            key.tap()
        }
        sleep(1); shot("pinyin-\(file)-1-letters")
        let space = ["空格", "space", "选定"].map({ app.keyboards.keys[$0] }).first { $0.exists } ?? app.keyboards.buttons["空格"]
        space.tap(); sleep(1); shot("pinyin-\(file)-2-word")
    }

    func testPinyin() throws {
        guard env["CHINESE"] != nil else { throw XCTSkip("no Chinese keyboard here") }
        tap("设置，个人资料"); sleep(1); tap("编辑资料"); sleep(1); tap("昵称"); sleep(3)
        pinyin("nihao", "name"); tap("保存"); sleep(1); XCTAssertTrue(shows("你好"), "the word did not arrive")
        // As letters this is longer than the title may be, as characters it is not.
        app.terminate(); app.launch(); tap("聚会记分"); sleep(2); tap("新建记分"); sleep(1); tap("标题（可选）"); sleep(3)
        pinyin("zhouwuwanshangdemajiangju", "title"); XCTAssertTrue(shows("周五晚上"), "the long word broke")
    }

    /// The minus sign that Android's number keys have and the iPhone's plain ones lack.
    func testNegativeScore() {
        tap("聚会记分"); sleep(2); tap("新建记分"); sleep(1); tap("积分（每局得分）"); sleep(1); press(["开始记分"]); sleep(2)
        tap("记一局"); sleep(1); tap("自由录入"); sleep(1); shot("minus-1-form")
        // The empty field has no name; it lies between its two buttons.
        let things = now()
        guard let less = things.first(where: { $0.button && $0.label == "−" }), let more = things.first(where: { $0.button && $0.label == "+" }) else { return XCTFail("no form") }
        touch(CGPoint(x: (less.frame.maxX + more.frame.minX) / 2, y: less.frame.midY)); sleep(2); shot("minus-2-keys")
        XCTAssertTrue(app.keyboards.keys["-"].exists, "the keyboard has no minus sign")
        app.keyboards.keys["-"].tap(); app.keyboards.keys["3"].tap(); app.keyboards.keys["5"].tap(); sleep(1); shot("minus-3-typed")
        XCTAssertTrue(says("-35"))
    }

    /// An invitation picked from the album; the script puts invite.png there.
    func testScanPicture() throws {
        guard env["ALBUM"] != nil else { throw XCTSkip("no picture was added") }
        tap("联机对局"); sleep(2); tap("输入房间码或扫码"); sleep(1); tap("扫码加入"); sleep(1); tap("从相册识别")
        choosePicture(new: true); XCTAssertTrue(shows("1234"), "the code was not read"); shot("scan-2-read")
    }

    /// With the keyboard up, can the button that goes on still be reached? Written down, to be looked at.
    func testKeyboardRoom() {
        func check(_ form: String, _ button: String) {
            sleep(1); shot("keys-\(form)")
            let keys = app.keyboards.firstMatch
            guard keys.exists, let b = now().last(where: { $0.button && $0.label.hasPrefix(button) }) else { return note("LAYOUT \(form): no keyboard or no \(button)") }
            if b.frame.maxY > keys.frame.minY + 1 { note("LAYOUT \(form): \(button) is under the keyboard") }
        }
        tap("联机对局"); sleep(2); tap("输入房间码或扫码"); sleep(1); tap("四位房间码"); sleep(1); app.typeText("1234"); check("room-code", "查找并加入")
        app.terminate(); app.launch(); tap("聚会记分"); sleep(2); tap("加入联机账本"); sleep(1); tap("房间码（4 位数字）"); sleep(1); app.typeText("1234"); check("ledger-code", "加入")
        app.terminate(); app.launch(); tap("设置，个人资料"); sleep(1); tap("联机服务器"); sleep(1)
        tap("服务器地址"); sleep(1); check("server-address", "保存"); tap("证书指纹（可选）"); sleep(1); check("server-pin", "保存")
    }
}
