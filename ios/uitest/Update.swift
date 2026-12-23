import XCTest

/// Before and after the app is installed over an older version of itself: nothing of the player's may get lost.
final class Before: Screen {
    func testLeaveThings() throws {
        try signUp()
        tap("设置，个人资料"); sleep(1); tap("宣纸"); sleep(1); tap("编辑资料"); sleep(1); tap("昵称"); sleep(2); app.typeText("abc"); sleep(1); tap("保存"); sleep(1)
        app.terminate(); app.launch(); begin("五子棋", "开始对局", computer: true); stone(7, 7); XCTAssertTrue(reads("2 手"))
        app.terminate(); app.launch(); tap("聚会记分"); sleep(2); tap("新建记分"); sleep(1); tap("开始记分"); sleep(2)
        app.terminate(); app.launch(); begin("中国象棋", "开始对局", computer: true); piece(4, 6, to: 4, 5); XCTAssertTrue(reads("2 手", within: 40)); shot("update-1-before")
    }
}

final class After: Screen {
    func testThingsAreThere() {
        shot("update-2-home"); XCTAssertTrue(shows("继续：中国象棋"))
        tap("继续"); XCTAssertTrue(reads("2 手")); shot("update-3-xiangqi")
        app.terminate(); app.launch(); tap("五子棋"); XCTAssertTrue(reads("2 手")); shot("update-4-gomoku")
        app.terminate(); app.launch(); tap("设置，个人资料"); XCTAssertTrue(shows("abc")); XCTAssertTrue(says("已加入 · ")); shot("update-5-profile")
        XCTAssertTrue(scrollsTo(env["VERSION"] ?? "版本", within: 30))
        app.terminate(); app.launch(); tap("聚会记分"); sleep(2); XCTAssertTrue(says(" 人 · "), "the ledger is gone"); shot("update-6-ledgers")
    }
}
