import XCTest

/// Internet rooms and ledgers over a line that breaks, and a phone put away meanwhile. The way to the server leads through
/// a relay on the Mac (relay.py), which cuts every connection while the file $CUT is there.
final class Line: Screen {
    private func cut(_ broken: Bool) {
        guard let path = env["CUT"] else { return }
        if broken { FileManager.default.createFile(atPath: path, contents: Data()) } else { try? FileManager.default.removeItem(atPath: path) }
    }
    override func tearDown() { cut(false); super.tearDown() }

    private func trouble() -> Bool { let t = now(); return ["连接中断", "连接已中断", "连接断开", "恢复连接", "重连", "重新连接"].contains { word in t.contains { $0.says(word) } } }

    /// Broken in sight, then broken while the phone is put away for longer than the app keeps trying.
    private func breaks(_ file: String, _ sign: String) {
        cut(true); XCTAssertTrue(until(45) { trouble() }, "the break goes unnoticed"); shot("line-\(file)-1-broken")
        sleep(4); cut(false); XCTAssertTrue(until(60) { !trouble() && says(sign) }, "not back by itself"); shot("line-\(file)-2-back")
        XCUIDevice.shared.press(.home); sleep(2); cut(true); sleep(50); cut(false); app.activate(); sleep(1)
        XCTAssertTrue(until(60) { !trouble() && says(sign) }, "not back after the phone was put away"); shot("line-\(file)-3-returned")
    }

    func testRoom() throws {
        try signUp()
        tap("联机对局"); sleep(2); tap("互联网"); sleep(1); tap("创建棋桌"); sleep(1); tap("斗地主"); sleep(1)
        find("创建", scroll: false).tap(); sleep(5); tap("准备"); sleep(2); tap("开始对局"); XCTAssertTrue(shows("倍数", within: 30))
        breaks("room", "倍数")
        dissolve(); XCTAssertTrue(shows("创建棋桌"))
    }

    func testLedger() throws {
        try signUp()
        tap("聚会记分"); sleep(2); tap("开联机账本"); sleep(1); tap("互联网"); sleep(1); XCTAssertNotNil(press(["开始记分"]))
        XCTAssertTrue(shows("人在线", within: 30)); shot("line-ledger-0-open")
        breaks("ledger", "人在线")
        // Killed: the page still knows which ledger this phone is in.
        app.terminate(); app.launch(); tap("聚会记分"); XCTAssertTrue(shows("正在进行的联机账本", within: 30)); shot("line-ledger-4-killed")
        tap("正在进行的联机账本"); XCTAssertTrue(shows("人在线", within: 30))
        press(["返回"]); sleep(1); XCTAssertNotNil(press(["结束账本"])); sleep(1); press(["结束账本"])
        XCTAssertTrue(until(20) { ready("开联机账本") != nil }); shot("line-ledger-5-ended")
    }
}
