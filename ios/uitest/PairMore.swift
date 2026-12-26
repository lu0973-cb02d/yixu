import CoreImage
import XCTest

/// The other ways two phones come together: a ledger, a typed address, a typed code, a link; whole hands of cards; a host
/// who goes away. HostMore and GuestMore run at the same time, like PhoneA and PhoneB.
class PairMore: Pair {
    /// "象棋棋盘，红方在下，3 手；…"
    func moves() -> Int? {
        guard let board = now().map(\.label).first(where: { $0.hasPrefix("象棋棋盘，") }), let end = board.range(of: " 手；") else { return nil }
        return Int(board[..<end.lowerBound].split(separator: "，").last ?? "")
    }
    /// Moves one soldier after the other whenever it is this phone's turn, until [count] moves are made. Everybody sees the
    /// own side below.
    func soldiers(from first: Int, until count: Int) {
        var column = first
        XCTAssertTrue(until(200) {
            if let n = moves(), n >= count { return true }
            if says("轮到你") { piece(column, 6, to: column, 5); column += 2; sleep(2) } else { press(["重新连接", "重连"]) }
            return false
        }, "the game does not go on: \(moves() ?? -1) of \(count)")
    }

    /// My own two cards, told to the other phone, which must not see them.
    func deal(_ me: String, _ other: String) {
        XCTAssertTrue(until(60) { cards().count >= 2 }, "no cards"); let mine = cards(); tell("cards-" + me, mine.joined(separator: "|"))
        let theirs = Set(hear("cards-" + other).split(separator: "|").map(String.init))
        XCTAssertTrue(theirs.isDisjoint(with: mine), "both phones show \(theirs.intersection(mine))")
    }
    func hand(_ names: [String], _ file: String) { XCTAssertTrue(keepOn(until: "下一手", within: 300, names), "the hand did not end"); shot("pair-\(file)-end") }

    /// The amount on the card of the player at this phone.
    func bet(_ n: String) {
        guard let me = now().last(where: { $0.label.hasSuffix("（我）") }) else { return XCTFail("no card of mine") }
        touch(me.centre); sleep(2); XCTAssertTrue(pick(n)); XCTAssertNotNil(press(["下注 " + n]), "cannot bet"); sleep(2)
    }
    func say(_ what: String) { press(["表情和快捷语"]); sleep(1); press([what]); sleep(1) }
    func heard(_ what: String) -> Bool { FileManager.default.fileExists(atPath: (env["PAIR"] ?? NSTemporaryDirectory()) + "/" + what) }
    /// The text of the QR code on screen.
    func readCode() -> String {
        let reader = CIDetector(ofType: CIDetectorTypeQRCode, context: nil, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])
        let found = CIImage(data: XCUIScreen.main.screenshot().pngRepresentation).flatMap { reader?.features(in: $0) } ?? []
        return found.compactMap { ($0 as? CIQRCodeFeature)?.messageString }.first ?? ""
    }
}

final class HostMore: PairMore {
    private func ledger(_ way: String, _ name: String) {
        tap("聚会记分"); sleep(2); tap("开联机账本"); sleep(1); XCTAssertTrue(pick(way)); press(["开始记分"])
        XCTAssertTrue(shows("人在线", within: 40)); let line = now().map(\.label).first { $0.hasPrefix("房间码 ") } ?? ""
        tell("ledger-" + name, String(line.dropFirst(4).prefix(4)))
        hear("ledger-\(name)-bet"); XCTAssertTrue(shows("2 人在线")); XCTAssertTrue(shows("底池 50")); shot("pair-ledger-\(name)-a1")
        // Nobody bets for somebody else who is here with a phone.
        if let other = now().last(where: { $0.label == "950" }) { touch(other.centre); XCTAssertTrue(shows("只有本人可以操作")); press(["关闭"]); sleep(1) } else { XCTFail("no 950") }
        bet("50"); XCTAssertTrue(shows("底池 100")); tell("ledger-\(name)-two")
        let me = String((now().last { $0.label.hasSuffix("（我）") }?.label ?? "").dropLast(3))
        press(["收池"]); sleep(1); XCTAssertTrue(pick(me)); XCTAssertNotNil(press(["确认收池"])); sleep(2); press(["完成"]); XCTAssertTrue(shows("第 2 轮"))
        XCTAssertTrue(shows("1050")); tell("ledger-\(name)-won"); hear("ledger-\(name)-back"); XCTAssertTrue(shows("2 人在线", within: 40)); shot("pair-ledger-\(name)-a2")
        press(["返回"]); sleep(1); XCTAssertNotNil(press(["结束账本"])); sleep(1); press(["结束账本"])
        XCTAssertTrue(until(20) { ready("开联机账本") != nil }); shot("pair-ledger-\(name)-a3"); tell("ledger-\(name)-over"); hear("ledger-\(name)-seen")
    }
    func test1Ledger() throws { try signUp(); together("1", "a", "b"); ledger("互联网", "net") }
    func test2NearLedger() { together("2", "a", "b"); ledger("Wi-Fi 热点", "near") }

    /// Opens a room and tells where it is: two simulators on one Mac do not find each other by searching.
    private func openAt(_ game: String, _ file: String) {
        _ = open("Wi-Fi / 热点", game); press(["邀请"]); sleep(3); shot("pair-\(file)-a1")
        let address = now().map(\.label).first { $0.range(of: "^[0-9.]+:[0-9]+$", options: .regularExpression) != nil }
        XCTAssertNotNil(address, "no address"); press(["完成"]); tell(file, address ?? "")
    }

    func test3Address() {
        together("3", "a", "b"); openAt("中国象棋", "address")
        hear("address-in"); startGame(); soldiers(from: 0, until: 4); shot("pair-address-a2"); hear("address-four")
        // The host's own phone is put away; the room has to be there again afterwards.
        XCUIDevice.shared.press(.home); sleep(40); app.activate(); sleep(2); soldiers(from: 4, until: 8); shot("pair-address-a3")
        tell("address-eight"); hear("address-left"); sleep(2); dissolve()
    }

    func test4Cards() {
        together("4", "a", "b"); tell("code", open("Wi-Fi / 热点", "德州扑克")); hear("code-in"); startGame()
        deal("a", "b"); hand(["过牌", "跟注", "弃牌", "补充筹码"], "holdem-a"); press(["下一手"]); tell("holdem-1"); hear("holdem-1b")
        XCTAssertTrue(until(60) { ready("下一手") == nil && cards().count >= 2 }, "no next hand"); shot("pair-holdem-a2")
        // Leaves in the middle of a hand; this phone goes on keeping the room for the others.
        press(["返回"]); sleep(2); press(["退出或解散"]); sleep(2); shot("pair-holdem-a3"); XCTAssertNotNil(press(["离开，对局继续", "离开并保留棋桌"])); sleep(3); shot("pair-holdem-a4")
        tell("holdem-left"); hear("holdem-over"); XCTAssertEqual(app.state, .runningForeground)
    }

    func test5Link() throws {
        try signUp(); together("5", "a", "b"); _ = open("互联网", "21点"); press(["邀请"]); sleep(3)
        let link = readCode(); XCTAssertTrue(link.hasPrefix("kboard://room/"), "the code reads \(link)"); press(["完成"]); tell("link", link)
        hear("link-in"); startGame(); XCTAssertTrue(until(60) { ready("加注 10") != nil }); press(["加注 10"]); sleep(1); press(["下注 10"])
        hand(["不买", "停牌"], "blackjack-a"); tell("link-over"); hear("link-left"); sleep(2); dissolve()
    }

    /// What one says appears on the other phone, in the room and at the table, and the host changes the game under both.
    func test6Evening() {
        together("6", "a", "b"); openAt("五子棋", "evening"); hear("evening-in")
        // Said again until the other phone has seen it: a bubble stays for a few seconds only.
        until(90) { say("手气真好"); return heard("evening-heard") }; shot("pair-evening-a2"); hear("evening-heard")
        press(["换个游戏或改规则"]); sleep(1); tap("飞行棋"); sleep(1); tap("闪电局"); sleep(1); XCTAssertNotNil(press(["换成飞行棋"])); XCTAssertTrue(shows("闪电局"))
        tell("evening-ludo"); startGame(); XCTAssertTrue(until(30) { ready("更多") != nil }); shot("pair-evening-a3")
        hear("evening-table"); XCTAssertTrue(shows("说：😂", within: 60), "nothing is heard at the table"); shot("pair-evening-a4"); tell("evening-laughed")
        hear("evening-left"); sleep(2); dissolve(); XCTAssertEqual(app.state, .runningForeground)
    }

    /// A move goes back and a game is drawn only when the other phone agrees; a refusal is told, and the game goes on.
    func test7Consent() {
        together("7", "a", "b"); openAt("五子棋", "consent"); hear("consent-in"); startGame()
        stones(7, until: 1); XCTAssertNotNil(press(["悔棋"])); XCTAssertTrue(shows("等对手回应")); shot("pair-consent-a1")
        XCTAssertTrue(until(60) { played() == 0 }, "the move did not go back"); XCTAssertTrue(says("对手同意悔棋")); shot("pair-consent-a2")
        stones(5, until: 2); XCTAssertTrue(shows("对手想悔棋", within: 60)); shot("pair-consent-a3"); XCTAssertNotNil(press(["不同意"]))
        hear("consent-refused"); XCTAssertEqual(played(), 2)
        press(["认输"]); sleep(1); press(["确认认输"]); sleep(3); press(["返回"]); sleep(2); press(["回到等候室"]); sleep(2)
        tap("换个游戏或改规则"); sleep(1); tap("中国象棋"); sleep(1); XCTAssertNotNil(press(["换成中国象棋"])); sleep(2); tell("consent-xiangqi"); startGame()
        XCTAssertNotNil(press(["求和"])); XCTAssertTrue(shows("双方同意和棋", within: 60)); shot("pair-consent-a4")
        hear("consent-left"); sleep(2); dissolve(); XCTAssertEqual(app.state, .runningForeground)
    }
}

final class GuestMore: PairMore {
    private func ledger(_ way: String, _ name: String, kept: Bool) {
        let code = hear("ledger-" + name)
        func goIn() {
            tap("聚会记分"); sleep(2); tap("加入联机账本"); sleep(1); XCTAssertTrue(pick(way)); allow(["允许", "Allow", "OK"])
            if way != "互联网" { XCTAssertTrue(until(60) { says(code) }, "the ledger is not found") }
            type(code, into: "房间码（4 位数字）"); press(["加入"]); XCTAssertTrue(shows("2 人在线", within: 40), "not in the ledger")
        }
        goIn(); shot("pair-ledger-\(name)-b1"); bet("50"); XCTAssertTrue(shows("底池 50")); tell("ledger-\(name)-bet")
        hear("ledger-\(name)-won"); XCTAssertTrue(shows("第 2 轮")); XCTAssertTrue(shows("1050"))
        // Killed. An internet ledger is remembered; one nearby is joined again. Either way the same place is kept.
        app.terminate(); sleep(4); app.launch()
        if kept { tap("聚会记分"); XCTAssertTrue(shows("正在进行的联机账本", within: 30)); tap("正在进行的联机账本"); XCTAssertTrue(shows("2 人在线", within: 40)) } else { goIn() }
        XCTAssertTrue(until(20) { let t = now(); return t.contains { $0.label.hasSuffix("（我）") } && t.contains { $0.label == "950" } && !t.contains { $0.label == "1000" } }, "another place at the table")
        shot("pair-ledger-\(name)-b2"); tell("ledger-\(name)-back"); hear("ledger-\(name)-over"); sleep(5); shot("pair-ledger-\(name)-b3")
        app.terminate(); app.launch(); tap("聚会记分"); sleep(2); shot("pair-ledger-\(name)-b4"); XCTAssertTrue(says(" 人 · "), "no last account on this phone"); tell("ledger-\(name)-seen")
    }
    func test1Ledger() throws { try signUp(); together("1", "b", "a"); ledger("互联网", "net", kept: true) }
    func test2NearLedger() { together("2", "b", "a"); ledger("Wi-Fi 热点", "near", kept: false) }

    private func form(_ way: String) { tap("联机对局"); sleep(2); tap(way); sleep(1); tap("输入房间码或扫码"); sleep(1) }
    private func comeIn() {
        XCTAssertTrue(until(60) { ready("准备") != nil || press(["确认加入", "查找并加入", "加入"]) != nil && ready("准备") != nil }, "cannot go in"); getReady()
    }

    private func goTo(_ address: String, _ file: String) {
        form("Wi-Fi / 热点"); press(["通过 IP 地址直连"]); sleep(1)
        type(address, into: "IP 地址和端口"); press(["连接此地址"]); XCTAssertTrue(shows("确认加入这张棋桌", within: 40), "nobody asks"); shot("pair-\(file)-b1")
        press(["确认加入"])
    }

    func test3Address() {
        together("3", "b", "a"); goTo(hear("address"), "address"); comeIn(); tell("address-in"); soldiers(from: 0, until: 4); shot("pair-address-b2"); tell("address-four")
        soldiers(from: 4, until: 8); shot("pair-address-b3"); hear("address-eight"); leave(); tell("address-left")
    }

    func test4Cards() {
        together("4", "b", "a"); let room = hear("code"); form("Wi-Fi / 热点"); type(room, into: "四位房间码"); press(["查找并加入"]); sleep(3); shot("pair-holdem-b1")
        comeIn(); tell("code-in"); deal("b", "a"); hand(["过牌", "跟注", "弃牌", "补充筹码"], "holdem-b"); press(["下一手"]); tell("holdem-1b"); hear("holdem-1")
        XCTAssertTrue(until(60) { ready("下一手") == nil && cards().count >= 2 }, "no next hand")
        hear("holdem-left"); sleep(3); shot("pair-holdem-b2"); hand(["过牌", "跟注", "弃牌", "补充筹码"], "holdem-alone"); tell("holdem-over")
    }

    func test5Link() throws {
        guard #available(iOS 16.4, *) else { throw XCTSkip("cannot open a link here") }
        try signUp(); together("5", "b", "a"); let link = hear("link"); app.open(URL(string: link)!); sleep(4); shot("pair-link-b1")
        comeIn(); tell("link-in"); XCTAssertTrue(until(60) { ready("加注 10") != nil }); press(["加注 10"]); sleep(1); press(["下注 10"])
        hand(["不买", "停牌"], "blackjack-b"); hear("link-over"); leave(); tell("link-left")
    }

    func test6Evening() {
        together("6", "b", "a"); goTo(hear("evening"), "evening")
        XCTAssertTrue(until(60) { ready("准备") != nil || press(["确认加入", "查找并加入", "加入"]) != nil && ready("准备") != nil }, "cannot go in")
        tell("evening-in"); XCTAssertTrue(shows("说：手气真好", within: 90), "nothing is heard in the room"); shot("pair-evening-b2"); tell("evening-heard")
        hear("evening-ludo"); XCTAssertTrue(shows("闪电局")); shot("pair-evening-b3"); getReady()
        XCTAssertTrue(until(60) { ready("更多") != nil }, "the other game does not begin"); tell("evening-table")
        until(60) { say("😂"); return heard("evening-laughed") }; shot("pair-evening-b4"); hear("evening-laughed"); leave(); tell("evening-left")
    }

    func test7Consent() {
        together("7", "b", "a"); goTo(hear("consent"), "consent")
        XCTAssertTrue(until(60) { ready("准备") != nil || press(["确认加入", "查找并加入", "加入"]) != nil && ready("准备") != nil }, "cannot go in"); tell("consent-in"); getReady()
        XCTAssertTrue(shows("对手想悔棋", within: 120)); shot("pair-consent-b1"); XCTAssertNotNil(press(["同意"])); XCTAssertTrue(until(30) { played() == 0 })
        stones(9, until: 2); XCTAssertNotNil(press(["悔棋"])); XCTAssertTrue(shows("对手不同意悔棋", within: 60)); shot("pair-consent-b2"); tell("consent-refused")
        hear("consent-xiangqi"); XCTAssertTrue(shows("中国象棋")); getReady()
        XCTAssertTrue(shows("对手求和", within: 120)); shot("pair-consent-b3"); XCTAssertNotNil(press(["同意"])); XCTAssertTrue(shows("双方同意和棋", within: 30)); shot("pair-consent-b4")
        leave(); tell("consent-left")
    }
}
