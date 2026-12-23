import XCTest

/// What differs between the two editions of the app.
enum Edition { static let id = "com.kc.board.oss" }

extension Screen {
    /// On the settings page, with the server set: joins it with its invite code, under a name of its own.
    func register(_ invite: String) {
        tap("加入服务器"); sleep(1)
        type(invite, into: "邀请码")
        shot("online-3-join")
        app.typeText("\n"); sleep(1)
        app.typeText(String(Int.random(in: 1000...9999)) + "\n")
        XCTAssertTrue(app.staticTexts["修改昵称"].waitForExistence(timeout: 60), "the server did not take us")
    }
}
