import XCTest

/// Accounts, rooms, parties, pictures and links, by touch. The server is our own, started on the same Mac by server.sh.
final class Together: Screen {
    func testOnlineRoom() throws {
        try signUp()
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

    /// Something to say, another game in the same room, and the evening's report.
    func testRoomEvening() throws {
        try signUp()
        tap("联机对局"); sleep(2); tap("互联网"); sleep(1); tap("创建棋桌"); sleep(1); tap("炸金花"); sleep(1)
        find("创建", scroll: false).tap(); sleep(5)
        tap("表情和快捷语"); sleep(1); shot("evening-1-panel"); tap("手气真好")
        XCTAssertTrue(shows("说：手气真好", within: 4)); shot("evening-2-said"); sleep(4)
        tap("表情和快捷语"); sleep(1); tap("😂"); XCTAssertTrue(shows("说：😂", within: 4)); shot("evening-3-face")
        tap("换个游戏或改规则"); sleep(1); tap("飞行棋"); sleep(1); shot("evening-4-choice"); tap("闪电局"); sleep(1)
        tap("换成飞行棋"); XCTAssertTrue(shows("闪电局")); sleep(1); shot("evening-5-ludo")
        tap("换个游戏或改规则"); sleep(1); tap("炸金花"); sleep(1); tap("换成炸金花"); sleep(3)
        tap("准备"); sleep(2); press(["开始对局"])
        XCTAssertTrue(keepOn(until: "下一手", within: 240, ["看牌", "弃牌"]), "the hand did not end"); shot("evening-6-hand")
        press(["返回"]); sleep(2); tap("今晚战报"); XCTAssertTrue(shows("炸金花")); sleep(1); shot("evening-7-report")
        tap("关闭"); sleep(1); tap("解散棋桌"); sleep(2); press(["解散棋桌"]); sleep(3)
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

    func testLink() throws {
        guard #available(iOS 16.4, *) else { throw XCTSkip("cannot open a link here") }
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
        choosePicture()
        sleep(3); shot("photo-2-editor")
        _ = find("裁切预览", scroll: false)
        tap("下一步"); sleep(2); tap("使用图片"); sleep(4); shot("photo-3-saved")
        _ = find("编辑图片")
    }

    func testAiSettings() { tap("设置，个人资料"); sleep(1); tap("添加 AI 配置"); sleep(2); shot("ai-1-form") }
}
