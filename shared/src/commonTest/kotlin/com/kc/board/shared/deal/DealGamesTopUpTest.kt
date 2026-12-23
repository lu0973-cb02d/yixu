package com.kc.board.shared.deal

import com.kc.board.shared.deal.holdem.HoldemRules
import com.kc.board.shared.deal.holdem.HoldemViewCodec
import com.kc.board.shared.table.TableGame
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DealGamesTopUpTest {
    private fun settledTable(game: TableGame, seats: Int): Pair<String, DealSession> {
        val rules = DealGames.defaultRules(game)
        val table = checkNotNull(DealGames.create(game, rules, seats, Random(7)))
        val random = Random(8)
        var guard = 0
        while (!table.betweenHands && guard++ < 2000) {
            val seat = table.waiting().min()
            check(table.act(seat, checkNotNull(table.computerMove(seat, 1, random))))
        }
        assertTrue(table.betweenHands)
        return rules to table
    }

    @Test fun brokeComputersAreToppedUpBetweenHands() {
        for (game in listOf(TableGame.ZHAJINHUA, TableGame.HOLDEM, TableGame.BLACKJACK)) {
            val (rules, table) = settledTable(game, 3)
            assertTrue(table.adjustBalance(1, -table.balance(1)), "$game drain")
            assertTrue(DealGames.broke(game, table, 1), "$game seat 1 should be broke")
            val topUps = DealGames.topUpComputers(game, rules, table, listOf(1, 2))
            assertEquals(listOf(1 to DealGames.initialBalance(game, rules)), topUps.filter { it.first == 1 }, "$game")
            assertEquals(DealGames.initialBalance(game, rules), table.balance(1), "$game")
            assertTrue(DealGames.topUpComputers(game, rules, table, listOf(1)).isEmpty(), "$game second call")
        }
    }

    /** 没筹码的人不在这一手里，桌上打到一半也能给他补；下一手他就回来了。 */
    @Test fun aSeatOutOfChipsSitsOutAndMayBeToppedUpMidHand() {
        for (game in listOf(TableGame.ZHAJINHUA, TableGame.HOLDEM, TableGame.BLACKJACK)) {
            val (_, table) = settledTable(game, 3)
            assertTrue(table.adjustBalance(1, -table.balance(1)), "$game drain")
            val random = Random(9)
            fun view() = table.view(DealSession.PUBLIC)
            fun step() { val seat = table.waiting().min(); check(table.act(seat, checkNotNull(table.computerMove(seat, 1, random)))) }
            var guard = 0
            while (!DealGames.viewInPlay(game, view()) && guard++ < 200) step()
            assertTrue(DealGames.viewInPlay(game, view()) && !table.betweenHands, "$game")
            assertEquals(listOf(false, true, false), (0..2).map { DealGames.mayAdjust(game, view(), it) }, "$game")
            assertTrue(!DealGames.mayAdjust(game, view(), 3) && !DealGames.mayAdjust(game, view(), -1), "$game")
            assertTrue(table.adjustBalance(1, 700), "$game")
            assertEquals(700, DealGames.balance(game, view(), 1), "$game")
            assertTrue(DealGames.mayAdjust(game, view(), 1) && 1 !in table.waiting(), "$game: still not in this hand")
            while (!table.betweenHands && guard++ < 2000) step()
            assertEquals(700, table.balance(1), "$game: the hand went on without them")
            assertTrue((0..2).all { DealGames.mayAdjust(game, view(), it) }, "$game: anyone between hands")
            while (!DealGames.viewInPlay(game, view()) && guard++ < 4000) step()
            assertTrue(!DealGames.mayAdjust(game, view(), 1), "$game: dealt in again")
        }
    }

    @Test fun pointGamesNeverTopUp() {
        val (rules, table) = settledTable(TableGame.DOUDIZHU, 3)
        assertTrue(DealGames.topUpComputers(TableGame.DOUDIZHU, rules, table, listOf(1, 2)).isEmpty())
    }

    /** 盲注每 5 手翻倍：初始筹码迟早不够一个大盲，补码要跟着涨，否则补了也上不了桌，牌桌就此停住。 */
    @Test fun topUpsKeepUpWithRisingBlinds() {
        val rules = HoldemRules(blindLevelHands = 5)
        val table = checkNotNull(DealGames.create(TableGame.HOLDEM, rules.encode(), 3, Random(3)))
        fun view() = checkNotNull(HoldemViewCodec.decode(table.view(0)))
        val random = Random(4)
        var steps = 0
        while (view().hand < 60) {
            assertTrue(steps++ < 20_000, "stuck in hand ${view().hand}")
            if (table.betweenHands) {
                val next = view().nextBigBlind
                val target = DealGames.topUpTo(TableGame.HOLDEM, rules.encode(), table)
                assertEquals(maxOf(1000, 20 * next).coerceAtMost(1_000_000), target)
                assertEquals(target, view().topUpTo)
                val short = (0..2).filter { table.balance(it) < next }
                val done = DealGames.topUpComputers(TableGame.HOLDEM, rules.encode(), table, listOf(0, 1, 2))
                assertEquals(short, done.map { it.first })
                assertTrue(done.all { it.second > 0 && table.balance(it.first) == target })
                assertTrue((0..2).all { table.balance(it) >= next })
            }
            val seat = table.waiting().min()
            assertTrue(table.act(seat, checkNotNull(table.computerMove(seat, 1, random))))
        }
        assertTrue(view().bigBlind > 1000)
    }
}
