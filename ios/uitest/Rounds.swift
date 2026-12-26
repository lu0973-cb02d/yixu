import XCTest

/// Whole games against the computer, each closed in the middle and opened again. The sound is on, as on a new phone.
final class Rounds: Screen {
    /// One hand of cards played to its end, and the next one dealt.
    private func finish(_ file: String, _ names: [String], within seconds: TimeInterval) {
        XCTAssertTrue(keepOn(until: "下一手", within: seconds, names), "the hand did not end")
        shot("round-\(file)-end"); press(["下一手"]); sleep(4)
        XCTAssertNil(ready("下一手")); shot("round-\(file)-next")
        XCTAssertEqual(app.state, .runningForeground)
    }

    /// Kills the app; the same cards have to lie there again.
    private func keeps(_ file: String, _ mine: [String]) {
        XCTAssertFalse(mine.isEmpty, "no cards are open"); reopen()
        XCTAssertTrue(until(15) { cards() == mine }, "other cards: \(mine) then, \(cards()) now"); shot("round-\(file)-kept")
    }

    func testGomoku() {
        begin("五子棋", "开始对局", computer: true)
        stone(7, 7); XCTAssertTrue(reads("2 手")); reopen(); XCTAssertTrue(reads("2 手")); shot("round-gomoku-kept")
        // Far apart, so that the computer soon wins.
        for (x, y) in [(0, 0), (14, 0), (0, 14), (14, 14), (7, 0), (0, 7), (14, 7), (7, 14), (3, 1), (11, 1), (3, 13), (11, 13),
                       (1, 3), (1, 11), (13, 3), (13, 11), (5, 2), (9, 12), (2, 9), (12, 5)] {
            until(25) { says("轮到你") || ready("再来一局") != nil }
            if ready("再来一局") != nil { break }
            stone(x, y); sleep(1)
        }
        XCTAssertTrue(until(15) { ready("再来一局") != nil }, "the computer never won"); shot("round-gomoku-end")
        press(["再来一局"]); sleep(2); tap("开始对局"); XCTAssertTrue(until(20) { says("轮到你") })
        stone(3, 3); sleep(4); shot("round-gomoku-next")
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testXiangqi() {
        begin("中国象棋", "开始对局", computer: true)
        // The cannon takes a horse and is taken back: two sounds at once, twice, and then more of them.
        piece(7, 7, to: 7, 0); XCTAssertTrue(reads("2 手", within: 40)); shot("round-xiangqi-taken"); sleep(3)
        piece(4, 6, to: 4, 5); XCTAssertTrue(reads("4 手", within: 40)); sleep(2)
        XCTAssertEqual(app.state, .runningForeground)
        reopen(); XCTAssertTrue(reads("4 手")); shot("round-xiangqi-kept")
        XCTAssertNotNil(press(["悔一步"])); XCTAssertTrue(reads("2 手"))
        piece(0, 6, to: 0, 5); XCTAssertTrue(reads("4 手", within: 40))
        if press(["认输"]) == nil { press(["更多"]); sleep(1); press(["认输"]) }
        sleep(1); XCTAssertNotNil(press(["确认认输"])); XCTAssertTrue(until(15) { ready("再来一局") != nil }); shot("round-xiangqi-end")
        press(["再来一局"]); sleep(2); tap("开始对局"); XCTAssertTrue(reads("0 手"))
    }

    func testLudo() {
        begin("飞行棋", "开始对局", computer: true)
        var rolls = 0
        let limit = Date().addingTimeInterval(80)
        while Date() < limit {
            if let did = press(["掷骰子", "起飞", "移动", "抵达终点", "到达"]) { if did == "掷骰子" { rolls += 1 } }
            else if let plane = now().last(where: { $0.enabled && $0.label.hasSuffix("号机") }) { touch(plane.centre) }
            sleep(1)
        }
        XCTAssertGreaterThan(rolls, 3); shot("round-ludo")
        reopen(); XCTAssertTrue(shows("回合")); XCTAssertFalse(reads("第 1 回合", within: 1)); shot("round-ludo-kept")
        XCTAssertTrue(until(40) { press(["掷骰子", "起飞", "移动", "抵达终点", "到达"]) != nil || now().contains { $0.enabled && $0.label.hasSuffix("号机") } })
        XCTAssertEqual(app.state, .runningForeground)
    }

    /// One step before a plane comes home, and one step before the last one does. Up to 2.1.2 the app was gone here.
    func testLudoArrives() {
        saved("LUDO", "KB3|LUDO|2|0:d4|1:d1|0:d5|1:d1|0:d4|1:d6|1:f3|1:d4|1:f3|0:d4|1:d2|1:f3|0:d1|1:d6|1:f2|1:d4|1:f2|0:d3|1:d6|1:f2|1:d6|1:f0|1:d1|1:f2|0:d2|1:d1|1:f0|0:d5|1:d1|1:f2|0:d2|1:d2|1:f3|0:d4|1:d2|1:f3|0:d6|0:f3|0:d4|0:f3|1:d6|1:f1|1:d6|1:f1|1:d2|1:f3|0:d2|0:f3|1:d1|1:f1|0:d3|0:f3|1:d2|1:f2|0:d1|0:f3|0:d4|0:f3|1:d5|1:f3|0:d2|0:f3|1:d4|1:f2|0:d5|0:f3|1:d4|1:f1|0:d4|0:f3|1:d2|1:f1|0:d6|0:f3|0:d4|1:d3|1:f1|0:d1")
        XCTAssertEqual(app.state, .runningForeground, "gone with the route on the board"); shot("ludo-home-1")
        XCTAssertNotNil(press(["抵达终点"]), "no plane can arrive"); sleep(4); shot("ludo-home-2")
        XCTAssertEqual(app.state, .runningForeground, "gone when the plane arrived"); XCTAssertTrue(says("进入终点") || says("抵达终点"))
        saved("LUDO", "KB3|LUDO|2|0:d2|1:d4|0:d3|1:d6|1:f0|1:d6|1:f0|1:d6|0:d6|0:f2|0:d1|0:f2|1:d4|0:d3|0:f2|1:d6|1:f1|1:d4|1:f1|0:d4|0:f2|1:d2|1:f1|0:d4|0:f2|1:d2|1:f1|0:d1|0:f2|1:d6|1:f0|1:d3|1:f0|0:d5|0:f2|1:d4|1:f0|0:d3|0:f2|1:d1|1:f0|0:d3|0:f2|1:d6|1:f0|1:d6|1:f2|1:d2|1:f0|0:d3|0:f2|1:d2|1:f2|0:d3|0:f2|1:d2|1:f1|0:d5|0:f2|1:d4|1:f0|0:d4|1:d3|1:f0|0:d3|1:d1|1:f0|0:d3|1:d5|1:f2|0:d4|1:d1|1:f2|0:d4|1:d6|1:f2|1:d5|1:f2|0:d3|1:d3|1:f0|0:d2|1:d2|1:f2|0:d3|1:d2|1:f1|0:d5|1:d4|1:f1|0:d5|1:d5|1:f0|0:d5|1:d2|1:f0|0:d6|0:f3|0:d2|0:f3|0:d5|0:f3|0:d4|0:f3|1:d5|1:f1|0:d6|0:f3|0:d2|0:f3|1:d4|1:f1|0:d1|0:f3|1:d2|1:f1|0:d2|0:f3|1:d2|1:f1|0:d2|0:f3|1:d1|1:f1|0:d3|0:f3|1:d6|1:f3|1:d6|1:f1|1:d4|1:f3|0:d1|0:f3|1:d3|1:f3|0:d3|0:f3|1:d3|1:f3|0:d5|0:f3|1:d5|1:f3|0:d3|0:f3|1:d4|1:f3|0:d1|0:f3|1:d2|1:f3|0:d6|0:f3|0:d1|0:f2|0:d1|0:f3|1:d6|1:f3|1:d4|1:f3|0:d4|1:d1|1:f3|0:d1|0:f3|0:d2|1:d6|1:f3|1:d5|1:f3|0:d6|0:f0|0:d1|0:f0|1:d4|1:f3|0:d1|0:f0|1:d2|0:d4|0:f0|1:d5|0:d2|0:f0|1:d6|1:f2|1:d4|1:f2|0:d3|0:f0|1:d4|1:f2|0:d4|0:f0|1:d3|1:f2|0:d4|0:f0|1:d1|1:f3|1:d5|1:f2|0:d1|0:f0|1:d1|1:f2|0:d1|0:f0|1:d4|1:f2|0:d1|0:f0|0:d2|0:f0|1:d1|0:d3|0:f0|1:d2|0:d2|0:f0|1:d2|0:d4|0:f0|1:d4|0:d5|0:f0|1:d4|0:d6|0:f0|0:d4|1:d5|0:d3|1:d4|0:d2|1:d6|1:f2|1:d6|1:f2|1:d3|1:f2|0:d1|1:d1|1:f2|0:d6|0:f1|0:d3|0:f1|1:d2|1:f2|0:d2|0:f1|1:d6|1:f0|1:d4|1:f0|0:d2|0:f1|1:d1|1:f0|0:d3|0:f1|1:d3|1:f0|0:d2|0:f1|1:d3|1:f2|0:d6|0:f1|0:d6|0:f1|0:d1|0:f1|1:d6|1:f2|1:d2|1:f0|0:d4|0:f1|1:d6|1:f0|1:d2|1:f0|0:d4|0:f1|1:d5|1:f2|0:d4|0:f1|1:d4|1:f2|0:d1|0:f1|1:d1|1:f2|0:d1|0:f1|1:d5|1:f0|0:d6|0:d3|0:f1|1:d2|1:f0|0:d3|1:d5|1:f0|0:d2")
        XCTAssertNotNil(press(["抵达终点"]), "the last plane cannot arrive"); XCTAssertTrue(shows("红方获胜")); sleep(2); shot("ludo-won")
        XCTAssertEqual(app.state, .runningForeground)
    }

    /// The die is mine: it stays until I touch it, or goes by itself once the box beside it is ticked.
    func testLudoDie() {
        saved("LUDO", "KB3|LUDO|4|0:d4|1:d1|2:d5|3:d1|0:d4|1:d6|1:f3|1:d4|1:f3|2:d4|3:d2|0:d2|1:d1|1:f3|2:d5|3:d4|0:d5|1:d3|1:f3|2:d6|2:f3|2:d5|2:f3|3:d2|0:d2|1:d1|1:f3|2:d5|2:f3|3:d2|0:d2|1:d2|1:f3|2:d4|2:f3|3:d6|3:f2|3:d5|3:f2|0:d5|1:d6|1:f1|1:d6|1:f1|1:d2|1:f3|2:d2|2:f3|3:d1|3:f2|0:d3|1:d2|1:f1|2:d4|2:f3|3:d2|3:f2|0:d5|1:d5|1:f3|2:d2|2:f3|3:d4|3:f2|0:d5|1:d2|1:f1|2:d4|2:f3|3:d2|3:f2|0:d4|1:d6|1:f3|1:d4|1:f1|2:d4|2:f3|3:d1|3:f2|0:d1|1:d4|1:f1|2:d1|2:f3|3:d1|3:f2|0:d5|1:d5|1:f1|2:d4|3:d6|3:f2|3:d4|3:f2|0:d6|0:f1|0:d2|0:f1|1:d2|1:f1|2:d5|3:d4|3:f2|0:d6|0:f3|0:d1|0:f3|0:d2|0:f3|1:d6|1:f3|1:d1|1:f3|2:d2|3:d2|3:f2|3:d6|3:f1|3:d4|3:f1|0:d2|0:f3|1:d1|1:f1|2:d5|3:d6|3:f0|3:d2|3:f0|0:d2|0:f1|1:d1|1:f1|2:d6|2:f0|2:d2|2:f0|3:d3|3:f0|0:d4|0:f3|1:d6|1:f3|1:d3|1:f3|2:d1|2:f0|3:d5|3:f0|0:d4|0:f1|1:d1|1:f3|2:d4|2:f0|3:d6|3:f0|3:d3|3:f1|0:d1|0:f3|1:d2|1:f3|2:d5|2:f0|3:d5|3:f1|0:d5|0:f1|1:d2|1:f3|2:d1|2:f0|3:d1|3:f1|0:d1|0:f3|1:d4|1:f3|2:d1|2:f3|2:d1|2:f0|3:d4|3:f0|0:d4|0:f1|1:d5|1:f3|2:d3|2:f0|3:d4|3:f1|0:d4|0:f1|1:d6|1:f3|1:d4|1:f3|2:d1|2:f0|3:d6|3:f0|3:d2|3:f1|0:d6|0:f2|0:d3|0:f1|1:d4|1:f3|2:d3|2:f0|3:d5|3:f1|3:d6|3:f3|3:d3|3:f0|0:d3|0:f2|1:d4|2:d3|2:f0|3:d5|3:f1|0:d5|0:f3|1:d3|2:d1|2:f0|3:d6|3:f3|3:d6|3:f3|3:d4|3:f1|3:d6|3:f3|3:d2|3:f1|0:d6|0:f1|0:d1|0:f1|1:d1|1:f1|1:d3|2:d4|2:f0|3:d3|3:f1|0:d1|0:f1|1:d5|2:d4|3:d2|3:f3|0:d4|0:f1|1:d5|2:d4|3:d4|3:f1|0:d3|0:f1|1:d4|2:d3|2:f0|2:d6|2:f1|2:d6|2:f2|2:d2|2:f2|3:d4|3:f3|0:d6|0:f0|0:d2|0:f1|1:d1|2:d6|2:f2|2:d2|2:f2|3:d5|3:f3|0:d3|0:f0|1:d2|2:d6|2:f1|2:d5|2:f2|3:d5|3:f3|0:d5|0:f0|1:d4|2:d4|2:f1|3:d5|3:f3|0:d3|0:f1|1:d6|1:f3|1:d4|1:f3|2:d4|2:f1|2:d6|2:f2|2:d4|2:f2|3:d2|3:f1|0:d5|1:d5|1:f3|2:d5|2:f1|3:d6|3:d3|3:f3|0:d6|0:f3|0:d2|0:f1|1:d6|1:f3|1:d3|1:f3|1:d6|1:f0|1:d2|1:f3|2:d6|2:f1|2:d2|2:f2|3:d6|3:f0|3:d2|3:f0")
        XCTAssertTrue(shows("轮到你掷骰")); let turn = now().first { $0.label.hasSuffix(" 回合") }?.label; shot("ludo-die-1")
        sleep(8); XCTAssertTrue(says("轮到你掷骰"), "it went untouched"); XCTAssertEqual(now().first { $0.label.hasSuffix(" 回合") }?.label, turn)
        XCTAssertNotNil(press(["自动投"])); XCTAssertTrue(until(12) { !says("轮到你掷骰") }, "ticked, it does not go"); sleep(1); shot("ludo-die-2")
        XCTAssertNotNil(press(["自动投"]))
    }

    func testBlackjack() {
        begin("21点", "开局")
        press(["加注 10"]); sleep(1); XCTAssertNotNil(press(["下注 10"]))
        XCTAssertTrue(until(25) { let t = now(); return ["停牌", "不买", "下一手"].contains { ready($0, among: t) != nil } })
        keeps("blackjack", cards())
        finish("blackjack", ["不买", "停牌"], within: 60)
        XCTAssertNotNil(ready("加注 10"))
    }

    func testZhajinhua() {
        begin("炸金花", "开局")
        // Everybody else may give up before it is this player's turn.
        XCTAssertTrue(until(90) { if ready("下一手") != nil { press(["下一手"]) }; return ready("看牌") != nil })
        press(["看牌"]); XCTAssertTrue(until(10) { cards().count == 3 })
        keeps("zhajinhua", cards())
        finish("zhajinhua", ["弃牌"], within: 200)
    }

    func testDoudizhu() {
        begin("斗地主", "开局")
        XCTAssertTrue(until(40) { let t = now(); return t.contains { $0.says("轮到你") } && cards().count >= 17 })
        keeps("doudizhu", cards())
        finish("doudizhu", ["出牌", "提示", "不出", "3 分", "2 分", "1 分", "不叫"], within: 400)
    }

    /// The tiles one may throw now, as they stand in the hand: the one just drawn comes last.
    private func tiles() -> [Thing] {
        now().filter { $0.button && $0.label.range(of: "^([一二三四五六七八九][万条筒]|[东南西北]风)", options: .regularExpression) != nil }
            .sorted { abs($0.frame.midY - $1.frame.midY) > 12 ? $0.frame.midY < $1.frame.midY : $0.frame.midX < $1.frame.midX }
    }

    /// Four winds in a row are rarely won by throwing whatever was drawn, but the hand always comes to its end.
    func testMahjong() {
        begin("苏州麻将", "开局")
        XCTAssertTrue(until(60) { if ready("下一手") != nil { press(["下一手"]) } else { press(["过"]) }; return tiles().count >= 13 }, "it is never this player's turn")
        let mine = tiles().map(\.label).sorted(); reopen()
        XCTAssertTrue(until(20) { tiles().map(\.label).sorted() == mine }, "other tiles: \(mine) then, \(tiles().map(\.label)) now"); shot("round-mahjong-kept")
        var thrown = 0
        XCTAssertTrue(until(700) {
            if ready("下一手") != nil { return true }
            if press(["胡", "过", "打出"]) != nil { usleep(300_000); return false }
            if let last = tiles().last { touch(last.centre); thrown += 1; if thrown == 12 { shot("round-mahjong-later") } }
            return false
        }, "the hand did not end")
        shot("round-mahjong-end"); press(["下一手"]); sleep(4)
        XCTAssertNil(ready("下一手")); shot("round-mahjong-next")
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testHoldem() {
        begin("德州扑克", "开局")
        XCTAssertTrue(until(60) { if ready("下一手") != nil { press(["下一手"]) }; return says("轮到你") })
        keeps("holdem", cards())
        // Whoever calls everything may lose everything, and is then offered new chips.
        finish("holdem", ["过牌", "跟注", "弃牌", "补充筹码"], within: 250)
    }
}
