import XCTest

/// Accounts, rooms, parties, pictures and links, by touch. The server is our own, started on the same Mac by server.sh.
final class Together: Screen {
    private let env = ProcessInfo.processInfo.environment

    private func type(_ text: String, into field: String) { tap(field); sleep(1); app.typeText(text); sleep(1) }

    /// The system's own questions sit outside the app.
    private func allow(_ labels: [String]) {
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for label in labels where system.buttons[label].waitForExistence(timeout: 4) { system.buttons[label].tap(); return }
    }

    private func shows(_ text: String) -> Bool {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.waitForExistence(timeout: 15)
    }

    /// Ends the table on screen, from its room page; that is asked once more.
    private func dissolve() {
        tap("返回"); sleep(2); tap("解散棋桌"); sleep(2)
        let again = app.buttons.matching(NSPredicate(format: "label == '解散棋桌'")).allElementsBoundByIndex
        if let last = again.last, last.isHittable { last.tap(); sleep(3) }
    }

    func testOnlineRoom() throws {
        guard let port = env["KBOARD_TEST_PORT"], let pin = env["KBOARD_TEST_PIN"], let invite = env["KBOARD_TEST_INVITE"] else { throw XCTSkip("no server") }
        tap("设置，个人资料"); sleep(1); tap("联机服务器"); sleep(1)
        type("localhost:" + port, into: "服务器地址")
        type(pin, into: "证书指纹（可选）")
        shot("online-1-server")
        tap("保存"); sleep(5); shot("online-2-saved")
        tap("加入服务器"); sleep(1)
        type(invite, into: "邀请码")
        shot("online-3-join")
        app.typeText("\n"); sleep(1)
        app.typeText("\n")
        XCTAssertTrue(app.staticTexts["修改昵称"].waitForExistence(timeout: 60))
        shot("online-4-joined")
        app.terminate(); app.launch(); sleep(2)
        tap("联机对局"); sleep(2); tap("互联网"); sleep(1); shot("online-5-rooms")
        tap("创建棋桌"); sleep(1); tap("斗地主"); sleep(1); shot("online-6-create")
        find("创建", scroll: false).tap(); sleep(6); shot("online-7-room")
        tap("准备"); sleep(2); tap("开始对局"); sleep(10); shot("online-8-table")
        // Killed in the middle of a game: the next visit goes back to the table by itself.
        app.terminate(); app.launch(); sleep(2)
        tap("联机对局"); XCTAssertTrue(shows("倍数")); sleep(3); shot("online-9-back")
        dissolve(); shot("online-10-left")
        XCTAssertTrue(shows("创建棋桌"))
        // An ended table is not gone back to.
        app.terminate(); app.launch(); sleep(2)
        tap("联机对局"); XCTAssertTrue(shows("创建棋桌")); shot("online-11-again")
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testNearbyRoom() {
        tap("联机对局"); sleep(2); tap("Wi-Fi / 热点"); sleep(1); tap("创建棋桌"); sleep(1); tap("五子棋"); sleep(1)
        find("创建", scroll: false).tap(); sleep(4); shot("lan-1-room")
        tap("邀请"); sleep(2); shot("lan-2-invite")
        tap("完成")
    }

    func testBluetoothPage() {
        tap("联机对局"); sleep(2); tap("蓝牙"); sleep(1); tap("搜索"); sleep(2)
        allow(["允许", "好", "Allow", "OK"]); sleep(2); shot("ble-1-simulator-has-none")
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testScanPage() {
        tap("联机对局"); sleep(2)
        tap("输入房间码或扫码"); sleep(1); tap("扫码加入"); sleep(1); tap("打开相机"); sleep(1)
        allow(["允许", "好", "Allow", "OK"]); sleep(3); shot("scan-1-simulator-has-no-camera")
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testLink() {
        sleep(2)
        app.open(URL(string: "kboard://room/1234/net/0123456789abcd")!); sleep(4); shot("link-1")
        XCTAssertTrue(find("1234", scroll: false).exists)
    }

    func testParty() {
        tap("聚会记分"); sleep(2); shot("party-1"); tap("新建记分"); sleep(2); shot("party-2-new")
        tap("开始记分"); sleep(3); shot("party-3-ledger")
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testPortrait() {
        tap("设置，个人资料"); sleep(1); tap("编辑资料"); sleep(1); tap("选择图片"); sleep(5); shot("photo-1-picker")
        let pictures = app.images.matching(NSPredicate(format: "identifier CONTAINS 'PXGGridLayout' OR label BEGINSWITH '照片' OR label BEGINSWITH 'Photo'"))
        XCTAssertTrue(pictures.firstMatch.waitForExistence(timeout: 30))
        var waited = 0
        while !pictures.firstMatch.isHittable && waited < 30 { sleep(1); waited += 1 }
        shot("photo-1-picker")
        pictures.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        sleep(5); shot("photo-2-editor")
        _ = find("裁切预览", scroll: false)
        tap("下一步"); sleep(2); tap("使用图片"); sleep(4); shot("photo-3-saved")
        _ = find("编辑图片")
    }

    func testAiSettings() { tap("设置，个人资料"); sleep(1); tap("添加 AI 配置"); sleep(2); shot("ai-1-form") }
}
