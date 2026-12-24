import XCTest

/// Two phones at one table, each in a simulator of its own; PhoneA and PhoneB run at the same time and wait for each other
/// through files in $PAIR.
class Pair: Screen {
    private func path(_ what: String) -> String { (env["PAIR"] ?? NSTemporaryDirectory()) + "/" + what }
    func tell(_ what: String, _ text: String = "yes") { try? text.write(toFile: path(what), atomically: true, encoding: .utf8) }
    @discardableResult func hear(_ what: String, within seconds: TimeInterval = 300) -> String {
        var text: String?
        until(seconds) { text = try? String(contentsOfFile: path(what), encoding: .utf8); return text != nil }
        XCTAssertNotNil(text, "never heard \(what)")
        return text ?? ""
    }
    /// Both phones begin a test together, however long one of them took over the one before.
    func together(_ test: String, _ me: String, _ other: String) { tell(test + me); hear(test + other, within: 1200) }
    func picture(_ what: String) { try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: path(what))) }

    func played() -> Int? {
        now().map(\.label).first { $0.hasPrefix("五子棋棋盘，") }.flatMap { Int($0.dropFirst(6).prefix { $0.isNumber }) }
    }
    /// Puts a stone in [row] whenever it is this phone's turn, until there are [count] on the board.
    func stones(_ row: Int, until count: Int) {
        var column = 1
        XCTAssertTrue(until(200) {
            if let n = played(), n >= count { return true }
            if says("轮到你") { stone(column, row); column += 2; sleep(2) }
            return false
        }, "the game does not go on: \(played() ?? -1) of \(count)")
    }
    /// A new room; its code.
    func open(_ way: String, _ game: String = "五子棋") -> String {
        tap("联机对局"); sleep(2)
        // The table of the test before may still be there, with its board in front.
        if ready("更多") != nil { press(["返回"]); sleep(2) }
        if press(["离开棋桌", "解散棋桌"]) != nil { sleep(2); press(["离开棋桌", "解散棋桌"]); sleep(3) }
        tap(way); sleep(1); tap("创建棋桌"); sleep(1); tap(game); sleep(1)
        find("创建", scroll: false).tap()
        XCTAssertTrue(until(30) { code() != nil }, "no room"); return code() ?? ""
    }
    private func code() -> String? { now().map(\.label).first { $0.range(of: "^[0-9]{4}$", options: .regularExpression) != nil } }
    /// Two ready players begin by themselves where no computer may fill in; elsewhere the host says when.
    func startGame() { getReady(); XCTAssertTrue(until(60) { ready("更多") != nil || press(["开始对局"]) != nil }, "the game does not begin") }
    func leave() {
        press(["返回"]); sleep(2); press(["离开棋桌"]); sleep(2); press(["离开棋桌"]); sleep(3); shot("pair-b-left")
        XCTAssertEqual(app.state, .runningForeground)
    }
    func getReady() { XCTAssertTrue(until(60) { press(["准备"]) != nil }, "cannot get ready"); sleep(1) }
}

/// Opens the rooms.
final class PhoneA: Pair {
    func test1Wifi() {
        together("1", "a", "b")
        tell("wifi", open("Wi-Fi / 热点")); shot("pair-wifi-a1"); hear("wifi-in"); startGame()
        stones(3, until: 6); shot("pair-wifi-a2"); tell("wifi-six")
        hear("wifi-back"); stones(4, until: 10); shot("pair-wifi-a3"); tell("wifi-ten")
        hear("wifi-left"); sleep(2); shot("pair-wifi-a4"); dissolve(); XCTAssertEqual(app.state, .runningForeground)
    }

    func test2Internet() throws {
        try signUp(); together("2", "a", "b")
        let room = open("互联网"); tap("邀请"); sleep(3); picture("invite.png"); shot("pair-net-a1"); tap("完成"); tell("net", room)
        hear("net-in"); startGame()
        stones(3, until: 6); shot("pair-net-a2"); tell("net-six")
        hear("net-back"); stones(4, until: 10); shot("pair-net-a3"); tell("net-ten"); hear("net-left"); sleep(2); dissolve()
    }
}

/// Comes in: over Wi-Fi by searching, over the internet with a picture of the invitation from its album.
final class PhoneB: Pair {
    func test1Wifi() {
        together("1", "b", "a")
        let room = hear("wifi")
        tap("联机对局"); sleep(2); tap("Wi-Fi / 热点"); sleep(1); tap("搜索")
        XCTAssertTrue(until(60) { says(room) }, "the room is not found"); shot("pair-wifi-b1")
        // The whole line of the list is one button; the page it opens asks once more.
        tap("房间码 " + room); sleep(2); if ready("准备") == nil { press(["加入"]) }
        getReady(); tell("wifi-in"); stones(11, until: 6); shot("pair-wifi-b2"); hear("wifi-six")
        // Killed at the table, then back.
        app.terminate(); sleep(4); app.launch(); tap("联机对局"); sleep(3); shot("pair-wifi-b3")
        until(20) { says("轮到你") || press(["重新连接", "重连"]) != nil }
        XCTAssertTrue(until(60) { says("6 手") }, "not back at the table"); shot("pair-wifi-b4"); tell("wifi-back")
        stones(12, until: 10); hear("wifi-ten"); leave(); tell("wifi-left")
    }

    func test2Internet() throws {
        try signUp(); together("2", "b", "a")
        hear("net"); hear("net-photo")
        tap("联机对局"); sleep(2); tap("互联网"); sleep(1); tap("输入房间码或扫码"); sleep(1); tap("扫码加入"); sleep(1); tap("从相册识别")
        choosePicture(new: true); sleep(2); shot("pair-net-b1")
        XCTAssertTrue(until(30) { ready("准备") != nil || press(["查找并加入", "确认加入", "加入"]) != nil }, "cannot go in")
        until(20) { ready("准备") != nil || press(["确认加入", "加入"]) != nil }
        getReady(); tell("net-in"); stones(11, until: 6); shot("pair-net-b2"); hear("net-six")
        // Put away for longer than the app keeps trying, then back.
        XCUIDevice.shared.press(.home); sleep(50); app.activate(); sleep(2)
        XCTAssertTrue(until(60) { says("6 手") && !says("重连") }, "not back at the table"); shot("pair-net-b3"); tell("net-back")
        stones(12, until: 10); hear("net-ten"); leave(); tell("net-left")
    }
}
