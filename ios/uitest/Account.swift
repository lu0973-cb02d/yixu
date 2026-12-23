import XCTest

/// The identity a server knows this phone by: its code copied, put away, and brought back. The server is our own.
final class Account: Screen {
    func testIdentity() throws {
        guard env["KBOARD_TEST_PORT"] != nil else { throw XCTSkip("no server") }
        try signUp(); tap("设置，个人资料"); sleep(1); tap("身份码"); sleep(2); shot("identity-1-code")
        let code = now().map(\.label).filter { !$0.contains(" ") && $0.range(of: "^[A-Za-z0-9._~+/=:-]{24,}$", options: .regularExpression) != nil }.max { $0.count < $1.count }
        XCTAssertNotNil(code, "no code to be read"); press(["复制身份码"]); XCTAssertTrue(shows("身份码已复制")); shot("identity-2-copied")
        tap("退出此身份"); sleep(1); XCTAssertNotNil(press(["退出此身份"])); XCTAssertTrue(scrollsTo("加入服务器", within: 20), "still signed in")
        tap("加入服务器"); sleep(2); XCTAssertTrue(pick("导入身份码")); type(code ?? "", into: "身份码"); shot("identity-3-typed"); press(["导入身份"])
        XCTAssertTrue(scrollsTo("修改昵称", within: 30), "the identity does not come back"); shot("identity-4-back")
    }
}
