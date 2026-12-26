package com.kc.board.shared.score

import com.kc.board.shared.table.TableGame
import kotlin.test.*

class ScoreBookTest {
    @Test fun theLineUnderAResultSaysHowThingsStand() {
        val board = ScoreBook(listOf("小明", "小红"))
        assertNull(board.standing(TableGame.GOMOKU, 0))
        board.record(listOf(0, 0), "第 1 局：和棋", 1)
        assertNull(board.standing(TableGame.GOMOKU, 0), "a draw is no score")
        board.record(listOf(1, -1), "第 2 局：小明 胜", 2); board.record(listOf(1, -1), "第 3 局：小明 胜", 3); board.record(listOf(-1, 1), "第 4 局：小红 胜", 4)
        // Against somebody who is not here now: not part of what stands between these two.
        board.record(listOf(1, 0), "第 5 局：小明 胜", 5)
        assertEquals("现在 2 比 1", board.standing(TableGame.GOMOKU, 0)); assertEquals("现在 1 比 2", board.standing(TableGame.GOMOKU, 1))
        assertEquals("小明 2 比 1 小红", board.standing(TableGame.XIANGQI, null))
        board.reset("小明", 6)
        assertNull(board.standing(TableGame.GOMOKU, 0))

        val flight = ScoreBook(listOf("甲", "乙", "丙"))
        flight.record(listOf(-1, 2, -1), "", 1); flight.record(listOf(-1, 2, -1), "", 2); flight.record(listOf(2, -1, -1), "", 3)
        assertEquals("乙 2 胜，甲 1 胜", flight.standing(TableGame.LUDO, 2))

        val cards = ScoreBook(listOf("小明", "电脑 甲", "电脑 乙"))
        cards.record(listOf(300, -100, -200), "", 1)
        assertNull(cards.standing(TableGame.HOLDEM, 0), "the first hand's result is on the table already")
        cards.record(listOf(-350, 350, 0), "", 2)
        // Chips bought are not chips won.
        cards.adjust(0, 1000, "补充筹码", "小明", 3)
        assertEquals("累计 -50", cards.standing(TableGame.HOLDEM, 0)); assertEquals("累计 +250", cards.standing(TableGame.HOLDEM, 1))
        assertNull(cards.standing(TableGame.HOLDEM, null))
    }

    @Test fun totalsAndRoundTrip() {
        val book = ScoreBook(listOf("你", "电脑 甲|x", "电脑 乙"))
        book.record(listOf(20, -10, -10), "第 1 手：庄家 19 点", 1L)
        assertTrue(book.adjust(1, 500, "补充筹码", "房主", 2L))
        assertFalse(book.adjust(1, 0, "无效", "房主", 3L))
        assertFalse(book.adjust(5, 10, "越界", "房主", 3L))
        assertEquals(listOf(20, 490, -10), book.totals)
        assertEquals(1, book.rounds)
        val copy = assertNotNull(ScoreBook.decode(book.encode()))
        assertEquals(book.totals, copy.totals)
        assertEquals(book.names, copy.names)
        assertEquals(book.entries, copy.entries)
        assertEquals("电脑 甲|x", copy.names[1])
    }

    @Test fun overflowFoldsIntoCarriedWithoutChangingTotals() {
        val book = ScoreBook(listOf("甲", "乙"))
        repeat(ScoreBook.LIMIT + 25) { book.record(listOf(1, -1), "局 $it", it.toLong()) }
        assertEquals(ScoreBook.LIMIT, book.entries.size)
        assertEquals(listOf(ScoreBook.LIMIT + 25, -(ScoreBook.LIMIT + 25)), book.totals)
        assertEquals(book.totals, ScoreBook.decode(book.encode())!!.totals)
    }

    @Test fun resetLeavesMarker() {
        val book = ScoreBook(listOf("甲", "乙"))
        book.record(listOf(1, -1), "胜", 1L)
        book.reset("你", 5L)
        assertEquals(listOf(0, 0), book.totals)
        assertEquals(ScoreKind.RESET, book.entries.single().kind)
    }

    @Test fun rejectsMalformed() {
        assertNull(ScoreBook.decode(""))
        assertNull(ScoreBook.decode("SB1|2|a|b|0,0|1|0|1|x|1|"))
        assertNull(ScoreBook.decode("SB1|0"))
    }

    @Test fun boardDeltasAreZeroSum() {
        assertEquals(listOf(1, -1), boardResultDeltas(TableGame.GOMOKU, 2, 0))
        assertEquals(listOf(-1, -1, 3, -1), boardResultDeltas(TableGame.LUDO, 4, 2))
        assertEquals(listOf(0, 0), boardResultDeltas(TableGame.XIANGQI, 2, null))
    }

    @Test fun undoneGameIsWithdrawnEvenAfterPointsWereChangedByHand() {
        val book = ScoreBook(listOf("甲", "乙"))
        assertFalse(book.retractLast())
        book.record(listOf(1, -1), "第 1 局", 1L)
        book.record(listOf(1, -1), "第 2 局", 2L)
        book.adjust(1, 5, "手动调整", "你", 3L)
        assertTrue(book.retractLast())
        assertEquals(listOf("第 1 局", "手动调整"), book.entries.map { it.note })
        assertEquals(listOf(1, 4), book.totals)
        book.reset("你", 4L)
        book.adjust(0, 2, "手动调整", "你", 5L)
        assertFalse(book.retractLast(), "a cleared sheet has no result to withdraw")
        assertEquals(listOf(2, 0), book.totals)
    }

    @Test fun summaryDropsTheNumberItWasWrittenWith() {
        val book = ScoreBook(listOf("甲", "乙"))
        book.record(listOf(1, -1), "第 1 局：甲 胜", 1)
        book.record(listOf(40, -40), "第 12 手：甲 对子 赢得底池 40", 2)
        book.adjust(0, 5, "第 3 局：补分", "甲", 3)
        book.record(listOf(0, 0), "和棋", 4)
        assertEquals(listOf("甲 胜", "甲 对子 赢得底池 40", "补分", "和棋"), book.entries.map { it.summary })
        // What is stored and sent stays as it was, so older versions still read it.
        assertEquals("第 1 局：甲 胜", book.entries[0].note)
    }
}
