package com.kc.board.shared.score

import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.table.TableGame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomLedgerTest {
    private val ledger = RoomLedger()
    private val ming = ledger.arrive("小明", "", emptyList())
    private val hong = ledger.arrive("小红", "", listOf(ming))

    @Test fun resultsGoWithThePeopleWhoChangeSeats() {
        ledger.record(TableGame.GOMOKU, listOf(ming, hong), listOf(1, -1), "第 1 局：1 号位 胜", 10)
        ledger.record(TableGame.GOMOKU, listOf(hong, ming), listOf(1, -1), "第 2 局：1 号位 胜", 20)
        ledger.record(TableGame.GOMOKU, listOf(ming, hong), listOf(1, -1), "第 3 局：1 号位 胜", 30)
        for ((seats, totals) in listOf(listOf(ming, hong) to listOf(1, -1), listOf(hong, ming) to listOf(-1, 1))) {
            val sheet = ledger.sheet(TableGame.GOMOKU, seats)
            assertEquals(totals, sheet.totals)
            assertEquals(seats.map(ledger::name), sheet.names)
            // Whoever won is named as they were then, not by the seat they have now.
            assertEquals(listOf("小明 胜", "小红 胜", "小明 胜"), sheet.entries.map { it.summary })
            assertEquals(sheet.encode(), assertNotNull(ScoreBook.decode(sheet.encode())).encode())
        }
    }

    @Test fun threePeopleTakeTurnsAtOneBoard() {
        val gang = ledger.arrive("阿强", "", listOf(ming, hong))
        ledger.record(TableGame.XIANGQI, listOf(ming, hong), listOf(1, -1), "第 1 局：小明 胜", 10)
        ledger.record(TableGame.XIANGQI, listOf(ming, gang), listOf(-1, 1), "第 2 局：阿强 胜", 20)
        ledger.record(TableGame.XIANGQI, listOf(hong, gang), listOf(0, 0), "第 3 局：和棋", 30)
        val sheet = ledger.sheet(TableGame.XIANGQI, listOf(ming, gang))
        assertEquals(listOf(0, 1), sheet.totals)
        assertEquals(3, sheet.rounds)
        // Two who never met and never played have nothing on their sheet.
        val stranger = ledger.arrive("新来的", "", listOf(ming, hong, gang))
        assertEquals(0, ledger.sheet(TableGame.XIANGQI, listOf(stranger, "s1")).rounds)
    }

    /** Devices on 2.1.3 and older bring nothing but a name. */
    @Test fun someoneWhoComesBackIsTheSamePersonAndNamesakesAreNot() {
        assertEquals(ming, ledger.arrive("小明", "", listOf(hong)))
        val other = ledger.arrive("小明", "", listOf(ming, hong))
        assertTrue(other != ming)
        ledger.rename(ming, "明哥")
        assertEquals(ming, ledger.arrive("明哥", "", listOf(hong)))
        assertEquals("明哥", ledger.name(ming))
        // The name everybody starts with is no name, and neither is that of an empty seat or a computer.
        val one = ledger.arrive(PlayerNickname.DEFAULT, "", listOf(ming))
        assertTrue(one != ledger.arrive(PlayerNickname.DEFAULT, "", listOf(ming)))
        ledger.rename("s1", "2 号位")
        assertTrue(ledger.arrive("2 号位", "", listOf(ming)) != "s1")
    }

    @Test fun anAccountOrTheKeyOfADeviceSaysWhoSomebodyIsWhateverTheirName() {
        val anna = ledger.arrive(PlayerNickname.DEFAULT, "u7", listOf(ming, hong))
        val bert = ledger.arrive(PlayerNickname.DEFAULT, "u8", listOf(ming, hong, anna))
        assertTrue(anna != bert)
        // Gone and back, under another name too; nobody else gets what is theirs, whatever they are called.
        assertEquals(anna, ledger.arrive("安娜", "u7", listOf(bert)))
        assertEquals("安娜", ledger.name(anna))
        assertTrue(ledger.arrive("安娜", "", listOf(bert)) != anna)
        assertTrue(ledger.arrive("小明", "u9", emptyList()) != ming)
        // Twice in the room at once: the second is somebody else, and does not take the place of the first.
        val twice = ledger.arrive("安娜", "u7", listOf(anna))
        assertTrue(twice != anna)
        assertEquals(anna, ledger.arrive("安娜", "u7", listOf(twice)))
    }

    @Test fun aNicknameIsNoHandAndMahjongHandsAreTold() {
        val leopard = ledger.arrive("豹子", "u1", emptyList()); val seats = listOf(leopard, hong)
        ledger.record(TableGame.ZHAJINHUA, seats, listOf(500, -500), "第 1 手：1 号位 其余玩家出局，赢得底池 1000", 10)
        assertEquals("最大一手：豹子在炸金花里赢 500", assertNotNull(EveningReport.of(ledger)).highlights.first())
        ledger.record(TableGame.MAHJONG, listOf(ming, leopard, hong, "c3"), listOf(-600, 900, -300, 0), "第 3 手：2 号位 胡 30 花（小门清、清一色）；1 号位 放冲", 20)
        assertEquals("最大一手：豹子在苏州麻将里赢 900（清一色）", assertNotNull(EveningReport.of(ledger)).highlights.first())
    }

    @Test fun aNameIsNotCutInTheMiddleOfAnEmoji() {
        val face = ledger.arrive("王" + "😀".repeat(8), "u1", emptyList())
        ledger.record(TableGame.GOMOKU, listOf(face, hong), listOf(1, -1), "第 1 局：1 号位 胜", 10)
        assertEquals("五子棋 1 局：王" + "😀".repeat(7) + " 1 胜", assertNotNull(EveningReport.of(ledger)).games.single())
    }

    @Test fun everyGameHasItsOwnSheet() {
        ledger.record(TableGame.HOLDEM, listOf(ming, hong, "c2"), listOf(300, -100, -200), "第 1 手：1 号位 同花顺 赢得 300", 10)
        ledger.record(TableGame.LUDO, listOf(ming, hong), listOf(-1, 1), "第 2 局：小红 胜", 20, listOf(1, 4))
        assertTrue(ledger.adjust(TableGame.HOLDEM, hong, 500, "补充筹码", "小明", 30))
        assertEquals(listOf(300, 400), ledger.sheet(TableGame.HOLDEM, listOf(ming, hong)).totals)
        assertEquals(listOf(-1, 1), ledger.sheet(TableGame.LUDO, listOf(ming, hong)).totals)
        ledger.reset(TableGame.LUDO, "小明", 40)
        assertEquals(listOf(0, 0), ledger.sheet(TableGame.LUDO, listOf(ming, hong)).totals)
        assertEquals(listOf(ScoreKind.RESET), ledger.sheet(TableGame.LUDO, listOf(ming, hong)).entries.map { it.kind })
        assertEquals(listOf(300, 400), ledger.sheet(TableGame.HOLDEM, listOf(ming, hong)).totals)
    }

    @Test fun totalsStayRightWhenOldLinesAreFoldedAway() {
        repeat(ScoreBook.LIMIT + 50) { ledger.record(TableGame.DOUDIZHU, listOf(ming, hong, "c2"), listOf(2, -1, -1), "第 $it 手", it.toLong()) }
        val full = ledger.sheet(TableGame.DOUDIZHU, listOf(hong, ming, "c2"))
        assertEquals(ScoreBook.LIMIT, full.entries.size)
        assertEquals(listOf(-450, 900, -450), full.totals)
        val short = ledger.sheet(TableGame.DOUDIZHU, listOf(hong, ming, "c2"), 40)
        assertEquals(40, short.entries.size)
        assertEquals(listOf(-450, 900, -450), short.totals)
        // The evening's report still has every one of them.
        assertEquals("斗地主 450 手：小明 +900，小红 -450", assertNotNull(EveningReport.of(ledger)).games.single())
        // Beyond what any evening has the oldest are in the totals only.
        repeat(4000) { ledger.record(TableGame.DOUDIZHU, listOf(ming, hong, "c2"), listOf(2, -1, -1), "第 $it 手", it.toLong()) }
        assertEquals(listOf(-4450, 8900, -4450), ledger.sheet(TableGame.DOUDIZHU, listOf(hong, ming, "c2")).totals)
        assertEquals(4000, ledger.lines.size)
    }

    @Test fun theEveningsReportTellsTheGoodThingsOfPeopleOnly() {
        assertNull(EveningReport.of(ledger))
        val seats = listOf(ming, hong, "c2")
        ledger.record(TableGame.HOLDEM, seats, listOf(-400, 150, 250), "第 1 手：3 号位 两对 赢得 250；2 号位 一对 赢得 150", 1000)
        ledger.record(TableGame.HOLDEM, seats, listOf(900, -500, -400), "第 2 手：1 号位 葫芦 赢得 900", 2000)
        for (n in 1..4) ledger.record(TableGame.GOMOKU, listOf(ming, hong), listOf(-1, 1), "第 $n 局：小红 胜", 3000L + n)
        ledger.record(TableGame.LUDO, listOf(ming, hong), listOf(1, -1), "第 7 局：小明 胜", 4000, listOf(5, 2))
        val report = assertNotNull(EveningReport.of(ledger))
        assertEquals(1000L to 4000L, report.from to report.to)
        assertEquals(listOf("德州扑克 2 手：小明 +500，小红 -350", "五子棋 4 局：小红 4 胜", "飞行棋 1 局：小明 1 胜"), report.games)
        assertEquals(listOf("最大一手：小明在德州扑克里赢 900（葫芦）", "最长连胜：小红在五子棋里连赢 4 局",
            "最大翻盘：小明在德州扑克里从 -400 打回 +500", "撞机最多：小明把 5 架飞机送回了机库"), report.highlights)
        assertEquals(report, EveningReport.decode(report.encode()))
        assertEquals("弈叙战报 · 12月26日", report.text("12月26日").lines().first())
        assertTrue("电脑" !in report.text(""))
    }
}
