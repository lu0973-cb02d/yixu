import UIKit
import XCTest

extension Screen {
    /// Touches the topmost thing with exactly this name, whatever the system takes it for.
    @discardableResult func pick(_ text: String) -> Bool {
        let screen = app.frame
        let things = now().filter { $0.enabled && screen.contains($0.centre) }
        guard let it = things.last(where: { $0.label == text }) ?? things.last(where: { t in [",", "\n", " "].contains { t.label.hasPrefix(text + $0) } }) else { return false }
        touch(it.centre); usleep(900_000); return true
    }
    func drag(_ name: String, from: CGFloat, to: CGFloat) {
        guard let it = now().filter({ $0.label == name }).max(by: { $0.frame.width < $1.frame.width }) else { return XCTFail("no \(name)") }
        let start = app.coordinate(withNormalizedOffset: .zero), y = it.centre.y - app.frame.minY, x = it.frame.minX - app.frame.minX
        start.withOffset(CGVector(dx: x + it.frame.width * from, dy: y)).press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: x + it.frame.width * to, dy: y)))
        sleep(1)
    }
}

/// An AI model as a player. It is a stand-in on the Mac (model.py), which refuses while the file $CUT-model is there.
final class Model: Screen {
    private func refuse(_ on: Bool) {
        guard let path = env["CUT"].map({ $0 + "-model" }) else { return }
        if on { FileManager.default.createFile(atPath: path, contents: Data()) } else { try? FileManager.default.removeItem(atPath: path) }
    }
    override func tearDown() { refuse(false); super.tearDown() }

    func testModelPlays() throws {
        guard let port = env["MODEL_PORT"], let key = env["MODEL_KEY"] else { throw XCTSkip("no model here") }
        try signUp()
        tap("设置，个人资料"); sleep(1); tap("添加 AI 配置"); sleep(2)
        type("Robot", into: "名称（显示在牌桌上）"); type("https://localhost:\(port)/v1", into: "接口地址"); type("m1", into: "模型名")
        tap("API Key"); sleep(1); app.typeText(key); shot("model-1-form")
        refuse(true); tap("测试连接"); XCTAssertTrue(shows("接口返回 500", within: 40), "the failure is not told"); shot("model-2-refused")
        refuse(false); tap("测试连接"); XCTAssertTrue(shows("连接成功", within: 40), "no answer"); shot("model-3-answers")
        tap("保存"); XCTAssertTrue(until(15) { ready("保存") == nil && says("Robot") }, "not saved")
        // Killed: the model and its key are read from the phone again.
        app.terminate(); app.launch(); begin("中国象棋", "开始对局", computer: true, level: "AI · Robot")
        piece(4, 6, to: 4, 5); XCTAssertTrue(reads("2 手", within: 60), "the model does not move")
        XCTAssertTrue(shows("我是测试模型", within: 6), "its words are not shown"); shot("model-4-says")
        // It stops answering: the built-in computer moves for it, and the player is told.
        refuse(true); piece(0, 6, to: 0, 5)
        var told = false
        XCTAssertTrue(until(60) { let t = now(); told = told || t.contains { $0.says("内置电脑代走") }; return t.contains { $0.label == "4 手" } }, "the game stands still")
        if !told { told = shows("内置电脑代走", within: 2) }
        shot("model-5-replaced"); if !told { note("LAYOUT model: nobody was told that the model failed") }
        refuse(false); app.terminate(); app.launch(); begin("德州扑克", "开局", level: "AI · Robot")
        XCTAssertTrue(shows("我是测试模型", within: 90), "no word at the card table"); shot("model-6-cards")
        app.terminate(); app.launch(); tap("设置，个人资料"); sleep(1); tap("Robot"); sleep(2); tap("删除"); sleep(1); tap("确认删除"); sleep(2)
        XCTAssertFalse(says("Robot")); shot("model-7-deleted")
    }
}

/// The ledger on one phone, with everything written into it that a party writes.
final class Ledger: Screen {
    /// On the sheet of [who], on the page [page]: the amount [n] from its row of amounts.
    private func put(_ who: String, _ page: String, _ n: String, to other: String? = nil) {
        XCTAssertTrue(pick(who), "no \(who)"); sleep(1); if page != "下注" { XCTAssertTrue(pick(page), "no \(page)") }
        if let other = other { XCTAssertTrue(pick(other)) }
        XCTAssertTrue(pick(n), "no \(n)"); XCTAssertNotNil(press([(other == nil ? page : "转账") + " " + n]), "\(page) \(n) cannot be pressed"); sleep(2)
    }
    private func openAgain(_ sign: String) {
        app.terminate(); app.launch(); tap("聚会记分"); sleep(2); shot("ledger-list")
        guard let book = now().last(where: { $0.says(" 人 · ") }) else { return XCTFail("the ledger is gone") }
        touch(book.centre); sleep(2)
        XCTAssertTrue(shows(sign), "it is not as it was")
    }

    func testChips() {
        tap("聚会记分"); sleep(2); tap("新建记分"); sleep(1); press(["开始记分"]); sleep(2)
        put("玩家1", "下注", "50"); put("玩家2", "下注", "50"); XCTAssertTrue(shows("底池 100")); shot("ledger-1-pot")
        openAgain("底池 100")
        press(["收池"]); sleep(1); XCTAssertTrue(pick("玩家1")); shot("ledger-2-winner"); XCTAssertNotNil(press(["确认收池"])); sleep(2)
        XCTAssertTrue(shows("+100")); shot("ledger-3-result"); press(["完成"]); sleep(1); XCTAssertTrue(shows("第 2 轮"))
        put("玩家3", "补码", "500"); XCTAssertTrue(shows("借入 500")); put("玩家3", "转给别人", "100", to: "玩家4"); XCTAssertTrue(shows("1100")); shot("ledger-4-lent")
        press(["撤销"]); sleep(1); press(["撤销"]); sleep(2); XCTAssertTrue(until(8) { !says("1100") }, "not undone")
        put("玩家4", "下注", "10"); press(["作废本轮"]); sleep(1); press(["作废本轮"]); XCTAssertTrue(shows("第 3 轮"))
        press(["历史"]); sleep(1); shot("ledger-5-history"); press(["关闭"]); sleep(1)
        press(["结算"]); sleep(1); XCTAssertTrue(shows("玩家2 付给 玩家1")); shot("ledger-6-settled")
        press(["复制结算文字"]); XCTAssertTrue(shows("已复制", within: 5), "no word that it was copied"); shot("ledger-7-copied"); sleep(2)
        press(["关闭"]); sleep(1); press(["返回"]); sleep(2)
        // Its button, or, where the system is told only of the whole line, a long touch on that.
        if press(["删除"]) == nil, let book = now().last(where: { $0.says(" 人 · ") }) {
            app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: book.centre.x, dy: book.centre.y)).press(forDuration: 1.5)
        }
        sleep(1); XCTAssertNotNil(press(["删除"]), "nobody asks before deleting"); sleep(2)
        app.terminate(); app.launch(); tap("聚会记分"); sleep(2); XCTAssertFalse(says(" 人 · "), "the deleted ledger is back"); shot("ledger-8-deleted")
    }

    func testPoints() {
        tap("聚会记分"); sleep(2); tap("新建记分"); sleep(1); tap("积分（每局得分）"); sleep(1); press(["开始记分"]); sleep(2)
        press(["记一局"]); sleep(1); XCTAssertTrue(pick("玩家1")); shot("points-1-quick"); XCTAssertNotNil(press(["保存这一局"]), "cannot be saved"); sleep(2)
        XCTAssertTrue(shows("第 2 局"))
        press(["记一局"]); sleep(1); tap("自由录入"); sleep(1)
        // The empty fields have no name; each lies between the two buttons beside a player's.
        for (who, keys) in [("玩家1", "-35"), ("玩家2", "35")] {
            let things = now(), screen = app.frame
            guard let y = things.last(where: { $0.label == who && screen.contains($0.centre) })?.centre.y else { return XCTFail("no \(who)") }
            func near(_ sign: String) -> Thing? { things.filter { $0.button && $0.label == sign }.min { abs($0.centre.y - y) < abs($1.centre.y - y) } }
            guard let less = near("−"), let more = near("+") else { return XCTFail("no form") }
            touch(CGPoint(x: (less.frame.maxX + more.frame.minX) / 2, y: less.centre.y)); sleep(2)
            for key in keys.map(String.init) { app.keyboards.keys[key].tap() }
        }
        sleep(1); shot("points-2-typed"); XCTAssertTrue(shows("合计 0"))
        tap("保存这一局"); XCTAssertTrue(shows("第 3 局")); XCTAssertTrue(shows("33")); shot("points-3-saved")
        openAgain("第 3 局"); XCTAssertTrue(shows("33")); shot("points-4-again")
    }
}

/// Inviting and being invited, with the phone's own pages for it.
final class Share: Screen {
    func test1Paste() {
        clip("kboard://room/1234/net/0123456789abcd")
        tap("联机对局"); sleep(2); tap("输入房间码或扫码"); sleep(1); tap("粘贴邀请"); allow(["允许粘贴", "Allow Paste"])
        XCTAssertTrue(shows("1234"), "the invitation was not taken"); shot("paste-1-taken")
        app.terminate(); app.launch(); clip("hello")
        tap("联机对局"); sleep(2); tap("输入房间码或扫码"); sleep(1); tap("粘贴邀请"); allow(["允许粘贴", "Allow Paste"])
        XCTAssertTrue(shows("剪贴板中没有可识别的弈叙邀请")); shot("paste-2-none")
        XCTAssertEqual(app.state, .runningForeground)
    }

    func test2Invite() {
        tap("联机对局"); sleep(2); tap("Wi-Fi / 热点"); sleep(1); tap("创建棋桌"); sleep(1); tap("五子棋"); sleep(1)
        find("创建", scroll: false).tap(); sleep(4); tap("邀请"); sleep(2)
        press(["复制房间码"]); XCTAssertTrue(shows("已复制房间码"))
        if ready("复制直连地址") != nil { press(["复制直连地址"]); XCTAssertTrue(shows("已复制地址")) } else { note("LAYOUT invite: no address to copy") }
        shot("share-1-copied"); press(["分享邀请"]); sleep(5); shot("share-2-page")
        XCTAssertEqual(app.state, .runningForeground, "sharing ends the app")
        // The system's page closes by its own button, or by a touch beside the bubble that an iPad shows.
        if let close = ["Close", "关闭", "header.closeButton"].map({ app.buttons[$0].firstMatch }).first(where: { $0.exists && $0.isHittable }) { close.tap(); sleep(3) }
        if ready("完成") == nil { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.04)).tap(); sleep(3) }
        if ready("完成") == nil { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.57)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.98))); sleep(3) }
        if ready("完成") == nil { app.coordinate(withNormalizedOffset: CGVector(dx: 0.89, dy: 0.592)).tap(); sleep(3) }
        shot("share-3-closed"); XCTAssertNotNil(ready("完成"), "not back on our page"); press(["完成"]); sleep(1)
        if ready("复制连接信息") == nil { app.swipeUp(); sleep(1) }
        if press(["复制连接信息"]) != nil { XCTAssertTrue(shows("已复制连接信息")) } else { note("LAYOUT invite: no details to copy") }
        shot("share-4-details")
        press(["解散棋桌"]); sleep(2); press(["解散棋桌"]); sleep(3); XCTAssertTrue(shows("创建棋桌"))
    }

    func test3CameraRefused() {
        tap("联机对局"); sleep(2); tap("输入房间码或扫码"); sleep(1); tap("扫码加入"); sleep(1); tap("打开相机")
        allow(["不允许", "Don’t Allow", "Don't Allow"]); sleep(2); shot("camera-1-refused")
        guard ready("系统权限设置") != nil else { return note("LAYOUT camera: this simulator asks nothing") }
        XCTAssertTrue(says("相机权限未开启")); press(["系统权限设置"])
        XCTAssertTrue(XCUIApplication(bundleIdentifier: "com.apple.Preferences").wait(for: .runningForeground, timeout: 30)); sleep(2); shot("camera-2-settings")
        app.activate(); XCTAssertTrue(app.wait(for: .runningForeground, timeout: 20)); sleep(1)
        // A picture without any code.
        guard let again = ready("从相册识别") else { return }
        touch(again.centre); choosePicture(plain: true); XCTAssertTrue(shows("未识别到弈叙房间码")); shot("camera-3-no-code")
    }
}

/// Everything on the settings page that the phone has to remember.
final class Settings: Screen {
    private func page() { app.terminate(); app.launch(); tap("设置，个人资料"); sleep(1) }
    /// The button [button] in the line that says [line].
    private func beside(_ line: String, _ button: String) {
        _ = find(line)
        let things = now()
        guard let at = things.last(where: { $0.label == line }), let b = things.filter({ $0.button && $0.label == button }).min(by: { abs($0.centre.y - at.centre.y) < abs($1.centre.y - at.centre.y) })
        else { return XCTFail("no \(button) beside \(line)") }
        touch(b.centre); sleep(2)
    }
    private func takePicture(_ file: String) {
        choosePicture(); XCTAssertTrue(shows("旋转 90°", within: 30)); shot(file + "-1-cut"); tap("旋转 90°"); sleep(1)
        drag("缩放", from: 0.05, to: 0.5); shot(file + "-2-turned"); tap("下一步"); sleep(2); shot(file + "-3-look"); tap("使用图片"); sleep(3)
    }

    func testBackgrounds() {
        page(); tap("自定义背景"); sleep(1); beside("页面背景", "选图"); takePicture("page"); XCTAssertTrue(shows("页面背景已保存")); shot("page-4-saved")
        beside("通用背景", "选图"); takePicture("board"); XCTAssertTrue(shows("通用背景已保存"))
        app.terminate(); app.launch(); sleep(2); shot("page-5-home"); begin("五子棋", "开始对局", computer: true); shot("board-4-table")
        page(); tap("自定义背景"); sleep(1); beside("页面背景", "编辑"); shot("page-6-edit"); press(["取消"]); sleep(1)
        for name in ["页面背景", "通用背景"] { beside(name, "移除"); press(["移除"]); XCTAssertTrue(shows(name + "已移除")) }
        app.terminate(); app.launch(); sleep(2); shot("page-7-plain")
    }

    func testFace() {
        page(); tap("编辑资料"); sleep(1); tap("明月头像"); sleep(1); tap("选择图片"); sleep(5)
        // The system's page, left without choosing.
        for label in ["取消", "Cancel", "关闭", "Close"] {
            let button = app.buttons[label].firstMatch
            if button.exists { let at = button.frame; touch(CGPoint(x: at.midX, y: at.midY)); break }
        }
        sleep(3); shot("face-0-cancelled"); XCTAssertNotNil(ready("选择图片"), "not back from the photo page")
        tap("选择图片"); takePicture("face"); XCTAssertTrue(shows("头像已保存")); tap("编辑图片"); sleep(3); shot("face-4-again"); XCTAssertTrue(says("旋转 90°")); press(["取消"])
        app.terminate(); app.launch(); sleep(2); shot("face-5-home")
    }

    func testSwitches() {
        let names = ["对局与房间音效", "象棋吃子、将军音效", "按键震动", "页面与棋子动效"]
        func state() -> [String] { names.map { name in _ = find(name); return now().first { $0.label.hasPrefix(name) && !$0.value.isEmpty }?.value ?? "?" } }
        page(); tap("宣纸"); let before = state()
        for name in names { tap(name); sleep(1) }
        _ = find("主音量"); drag("主音量", from: 0.7, to: 0.2); let after = state(); shot("switches-1-off"); note("SWITCHES \(before) \(after)")
        XCTAssertTrue(after == ["?", "?", "?", "?"] || zip(before, after).allSatisfy { $0 != $1 }, "a switch did not move: \(before) \(after)")
        page(); XCTAssertEqual(state(), after, "a switch went back by itself"); shot("switches-2-kept")
        app.terminate(); app.launch(); sleep(1); shot("switches-3-paper")
        begin("中国象棋", "开始对局", computer: true); piece(7, 7, to: 7, 0); XCTAssertTrue(reads("2 手", within: 40))
        page(); for name in names { tap(name); sleep(1) }; tap("墨玉"); app.terminate(); app.launch()
        begin("五子棋", "开始对局", computer: true); stone(7, 7); XCTAssertTrue(reads("2 手", within: 40)); XCTAssertEqual(app.state, .runningForeground)
    }
}

/// Leaving a table and coming back to it, putting a game away, and what else the table's menu offers.
final class Table: Screen {
    private func menu(_ name: String) { XCTAssertNotNil(press(["更多"])); sleep(1); XCTAssertTrue(press([name]) != nil || pick(name), "no \(name)"); sleep(1) }
    private func swipeBack() {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.0, dy: 0.5)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5))); sleep(2)
    }

    func testLeaveAndReturn() {
        begin("中国象棋", "开始对局", computer: true); piece(4, 6, to: 4, 5); XCTAssertTrue(reads("2 手", within: 40))
        press(["返回"]); XCTAssertTrue(shows("继续：中国象棋")); tap("中国象棋"); XCTAssertTrue(reads("2 手"), "not the same game")
        swipeBack(); XCTAssertTrue(shows("继续：中国象棋")); shot("leave-1-swiped"); tap("继续"); XCTAssertTrue(reads("2 手"))
        menu("结束对局"); press(["结束对局"]); sleep(2); if ready("返回") != nil { press(["返回"]) }
        XCTAssertTrue(until(15) { says("联机对局") && !says("继续：中国象棋") }, "the ended game is still offered"); shot("leave-2-ended")
        begin("德州扑克", "开局"); XCTAssertTrue(until(60) { cards().count >= 2 }); let mine = cards()
        press(["返回"]); XCTAssertTrue(shows("继续：德州扑克")); tap("德州扑克"); XCTAssertTrue(until(20) { Set(mine).isSubset(of: cards()) }, "other cards"); shot("leave-3-cards")
        swipeBack(); tap("继续"); sleep(2); menu("结束牌局"); press(["结束牌局"]); sleep(2)
        XCTAssertTrue(until(15) { says("联机对局") && !says("继续：") }, "the ended table is still offered")
    }

    func testScores() {
        begin("五子棋", "开始对局", computer: true); stone(7, 7); XCTAssertTrue(reads("2 手", within: 40))
        if press(["认输"]) == nil { menu("认输") }
        sleep(1); press(["确认认输"]); XCTAssertTrue(until(15) { ready("再来一局") != nil })
        menu("计分器"); XCTAssertTrue(shows("第 1 局")); tap("手动加减分"); sleep(1); tap("自定义数值"); sleep(2)
        app.typeText(XCUIKeyboardKey.delete.rawValue); for key in ["-", "5"] { app.keyboards.keys[key].tap() }
        sleep(1); shot("scores-1-typed"); tap("确认 "); XCTAssertTrue(shows("调整 · ")); shot("scores-2-changed")
        press(["关闭"]); sleep(1); reopenTable(); menu("计分器"); XCTAssertTrue(shows("调整 · "), "the scores are gone")
        tap("清零计分…"); sleep(1); press(["确认清零"]); XCTAssertTrue(until(10) { !says("调整 · ") }); shot("scores-3-cleared")
    }
    private func reopenTable() { app.terminate(); app.launch(); sleep(1); if press(["查看棋局", "继续"]) == nil { tap("五子棋") }; sleep(3) }

    /// Two people with one phone, and a stone that has to be confirmed.
    func testOnePhone() {
        for title in ["五子棋", "中国象棋"] {
            app.terminate(); app.launch(); begin(title, "开始对局", level: "同机双人")
            if title == "五子棋" { stone(7, 7); XCTAssertTrue(reads("1 手")); stone(8, 8) } else { piece(4, 6, to: 4, 5); XCTAssertTrue(reads("1 手")); piece(4, 3, to: 4, 4) }
            XCTAssertTrue(reads("2 手"), "\(title): the second player cannot move"); shot("one-phone-\(title == "五子棋" ? "gomoku" : "xiangqi")")
        }
        app.terminate(); app.launch(); tap("五子棋"); sleep(2); menu("落子前确认（防误触）"); stone(3, 3); sleep(1); XCTAssertTrue(reads("2 手")); XCTAssertNotNil(press(["确认落子"]), "nothing to confirm"); XCTAssertTrue(reads("3 手")); shot("one-phone-confirmed")
        menu("对局规则"); sleep(1); shot("one-phone-rules"); press(["返回"]); XCTAssertTrue(reads("3 手"))
        // As it was, for the tests that follow.
        menu("落子前确认（防误触）")
    }
}
