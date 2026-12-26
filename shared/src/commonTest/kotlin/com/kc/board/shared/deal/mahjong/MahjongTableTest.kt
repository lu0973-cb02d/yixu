package com.kc.board.shared.deal.mahjong

import com.kc.board.shared.deal.DealSession
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun t1(text: String): Tile = requireNotNull(Tile.decode(text))

/**
 * A full 152-tile wall for [MahjongTable.withWall]. Hands are given in full (13 tiles, the dealer 14; unspecified tiles are
 * padded from the leftovers). [draws] are the first tiles drawn from the front, [tail] the replacement tiles in the order
 * they will be taken from the back. The leftover flowers sit in the middle of the wall.
 */
private fun wallWith(
    dealer: Int, h0: String = "", h1: String = "", h2: String = "", h3: String = "", draws: String = "", tail: String = "",
): List<Tile> {
    val specs = listOf(tiles(h0), tiles(h1), tiles(h2), tiles(h3))
    val drawList = tiles(draws)
    val tailList = tiles(tail)
    val pool = Tile.set().toMutableList()
    for (x in specs.flatten() + drawList + tailList) require(pool.remove(x)) { "tile $x used too often in script" }
    val nonFlower = pool.filter { !it.isFlower }.toMutableList()
    val flowerPool = pool.filter { it.isFlower }
    val out = mutableListOf<Tile>()
    for (s in 0 until 4) {
        val need = if (s == dealer) 14 else 13
        require(specs[s].size <= need)
        out += specs[s]
        repeat(need - specs[s].size) { out += nonFlower.removeFirst() }
    }
    out += drawList
    val half = nonFlower.size / 2
    out += nonFlower.subList(0, half) + flowerPool + nonFlower.subList(half, nonFlower.size)
    out += tailList.reversed()
    return out
}

private const val B = "1m3m5m7m9m 2s4s6s8s 2p4p6p8p"
private const val C = "2m4m6m8m 1s3s5s7s9s 1p3p5p7p"
private const val D = "4m6m8m 2s3s5s7s9s 1p3p5p7p9p"
private const val E2 = "3m6m9m 1s4s7s 3p6p9p 8p 1z2z3z"
/** Waits on 5m; a win is 小门清 + 风暗刻: 12 花. */
private const val A = "1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m"
private const val S2 = "1p2p3p 4s5s6s 7m8m9m 3z3z3z 5m"

private val rules0 = MahjongRules()

private fun table(
    dealer: Int = 0, h0: String = B + "4z", h1: String = A, h2: String = C, h3: String = D, draws: String = "", tail: String = "",
    rules: MahjongRules = rules0, dice: List<Int> = listOf(1, 2),
) = MahjongTable.withWall(rules, wallWith(dealer, h0, h1, h2, h3, draws, tail), dealer, dice)

private fun MahjongTable.v(viewer: Int = 0): MahjongView =
    requireNotNull(MahjongViewCodec.decode(view(viewer))) { "view of $viewer does not decode" }

private fun MahjongTable.ok(seat: Int, move: String) = assertTrue(act(seat, move), "move $move by $seat rejected")

private fun MahjongTable.noChange(seat: Int, move: String) {
    val r = revision
    val before = encode()
    assertFalse(act(seat, move), "move $move by $seat should be illegal")
    assertEquals(r, revision)
    assertEquals(before, encode())
}

private fun MahjongTable.hasAction(seat: Int, move: MahjongMove) = move in v(seat).actions

private fun MahjongTable.settleAll() {
    for (s in 0..3) if (v(s).phase == MahjongPhase.SETTLED) ok(s, "n")
}

private fun assertZeroSum(d: List<Int>) = assertEquals(0, d.sum())

class MahjongTableTest {

    // ---------------------------------------------------------------- start

    @Test fun startState() {
        val t = table(dealer = 2, h2 = B + "4z", h0 = C, h3 = D)
        val v = t.v(2)
        assertEquals(4, t.seats)
        assertEquals(MahjongPhase.TURN, v.phase)
        assertEquals(1, v.hand)
        assertEquals(setOf(2), t.waiting())
        assertEquals(2, v.active)
        assertEquals(14, v.myHand.size)
        assertNull(v.drawn)
        assertEquals(v.myHand.sorted(), v.myHand)
        assertEquals(listOf(true), v.seats.filter { it.seat == 2 }.map { it.dealer })
        assertEquals(1, v.seats.count { it.dealer })
        assertEquals(listOf(13, 13, 14, 13), v.seats.map { it.handCount })
        assertEquals(152 - 53, v.wallRemaining)
        assertEquals(listOf(1, 2), v.dice)
        assertFalse(v.baozi)
        assertTrue(v.seats.all { it.flowers.isEmpty() && it.melds.isEmpty() && it.discards.isEmpty() && it.revealed == null })
        assertFalse(t.betweenHands)
        assertEquals(0, t.revision)
        assertEquals(0, t.balance(0))
        assertNull(t.takeSettlement())
        // 庄家可打的牌去重
        val discards = v.actions.filterIsInstance<MahjongMove.Discard>().map { it.tile }
        assertEquals(v.myHand.distinct(), discards)
        assertTrue(t.v(0).actions.isEmpty())
    }

    @Test fun invalidWallRejected() {
        assertFailsWith<IllegalArgumentException> { MahjongTable.withWall(rules0, Tile.set().drop(1), 0) }
        assertFailsWith<IllegalArgumentException> { MahjongTable.withWall(rules0, Tile.set(), 4) }
        assertFailsWith<IllegalArgumentException> { MahjongTable.withWall(rules0, Tile.set(), 0, listOf(0, 3)) }
    }

    @Test fun randomStartComesFromRandom() {
        val dealers = (1..40).map { MahjongTable(rules0, Random(it)).waiting().single() }.toSet()
        assertTrue(dealers.size > 1)
        assertEquals(MahjongTable(rules0, Random(5)).encode(), MahjongTable(rules0, Random(5)).encode())
        for (seed in 1..30) {
            val v = MahjongTable(rules0, Random(seed)).v(0)
            assertEquals(2, v.dice.size)
            assertTrue(v.dice.all { it in 1..6 })
            assertEquals(v.dice[0] == v.dice[1], v.baozi)
            assertEquals(1, v.seats.count { it.dealer })
        }
        assertTrue((1..60).any { MahjongTable(rules0, Random(it)).v(0).baozi })
    }

    // ---------------------------------------------------------------- 补花

    @Test fun flowersOnDealAreReplacedIncludingChains() {
        // 2 号位开局 2 张花，从牌尾补到的第一张又是花
        val h2 = "1a1f 2m4m6m8m 1s3s5s7s9s 1p3p"
        val t = table(h2 = h2, tail = "1g 5m 6m")
        val v = t.v(2)
        assertEquals(3, v.seats[2].flowers.size)
        assertTrue(v.seats[2].flowers.all { it.isFlower })
        assertEquals(13, v.myHand.size)
        assertTrue(v.myHand.none { it.isFlower })
        assertTrue(v.myHand.contains(t1("5m")) && v.myHand.contains(t1("6m")))
        assertEquals(152 - 53 - 3, v.wallRemaining)
        assertEquals(13, v.seats[2].handCount)
    }

    @Test fun dealerFlowersAreReplacedToo() {
        val t = table(h0 = B + "1d", tail = "9p")
        val v = t.v(0)
        assertEquals(listOf(t1("1d")), v.seats[0].flowers)
        assertEquals(14, v.myHand.size)
        assertTrue(v.myHand.contains(t1("9p")))
    }

    @Test fun flowerDrawnDuringPlayIsRevealedAndReplaced() {
        val t = table(draws = "1d", tail = "2d 9p")
        t.ok(0, "d4z")
        val v = t.v(1)
        assertEquals(MahjongPhase.TURN, v.phase)
        assertEquals(1, v.active)
        assertEquals(2, v.seats[1].flowers.size)
        assertEquals(t1("9p"), v.drawn)
        assertEquals(13, v.myHand.size)
        assertEquals(152 - 53 - 1 - 2, v.wallRemaining)
        assertTrue(v.myHand.none { it.isFlower })
    }

    // ---------------------------------------------------------------- 自摸 / 放冲

    @Test fun selfDrawnPaysAllAndRotatesDealer() {
        val t = table(draws = "5m")
        assertEquals(listOf(t1("5m")), t.v(1).waits)
        t.ok(0, "d4z")
        val v = t.v(1)
        assertEquals(t1("5m"), v.drawn)
        assertTrue(MahjongMove.Win in v.actions)
        assertTrue(t.hasAction(1, MahjongMove.Discard(t1("5m"))))
        t.ok(1, "h")
        val s = t.v(2)
        assertEquals(MahjongPhase.SETTLED, s.phase)
        assertEquals(listOf(1), s.winners)
        assertTrue(s.selfDrawn)
        assertEquals(-1, s.discarder)
        assertEquals(listOf(-12, 36, -12, -12), s.lastResults)
        assertEquals(listOf("2 号位：底花 5 + 软花 2 + 小门清 5 = 12 花 · 每家付 12 分"), s.breakdown)
        assertEquals(listOf(-12, 36, -12, -12), (0..3).map { t.balance(it) })
        val hr = assertNotNull(t.takeSettlement())
        assertEquals(1, hr.hand)
        assertEquals(listOf(-12, 36, -12, -12), hr.deltas)
        assertTrue(hr.summary.contains("2 号位"))
        assertNull(t.takeSettlement())
        assertTrue(t.betweenHands)
        assertEquals(-1, s.active)
        // 胡者的手牌亮出，其他人不亮
        assertEquals(14, s.seats[1].revealed?.size)
        assertNull(s.seats[0].revealed); assertNull(s.seats[2].revealed)
        // 下一手：全员准备后开始，胡者坐庄
        assertEquals(setOf(0, 1, 2, 3), t.waiting())
        for (seat in 0..2) { t.ok(seat, "n"); assertEquals(MahjongPhase.SETTLED, t.v(0).phase) }
        t.noChange(2, "n")
        t.ok(3, "n")
        val n = t.v(1)
        assertEquals(2, n.hand)
        assertEquals(MahjongPhase.TURN, n.phase)
        assertEquals(1, n.active)
        assertTrue(n.seats[1].dealer)
        assertEquals(1, n.seats.count { it.dealer })
        assertTrue(n.winners.isEmpty() && n.breakdown.isEmpty() && n.lastResults.isEmpty())
        assertEquals(36, n.seats[1].score)
    }

    @Test fun discardWinPaidByDiscarderOnly() {
        val t = table(h0 = B + "5m")
        t.ok(0, "d5m")
        assertEquals(MahjongPhase.CLAIM, t.v(1).phase)
        assertEquals(setOf(1), t.waiting())
        assertEquals(listOf(MahjongMove.Win, MahjongMove.Pass), t.v(1).actions)
        assertEquals(t1("5m"), t.v(1).lastDiscard)
        assertEquals(0, t.v(1).active)
        assertTrue(t.v(0).actions.isEmpty() && t.v(2).actions.isEmpty())
        t.ok(1, "h")
        val s = t.v(0)
        assertEquals(listOf(1), s.winners)
        assertFalse(s.selfDrawn)
        assertEquals(0, s.discarder)
        assertEquals(listOf(-12, 12, 0, 0), s.lastResults)
        assertEquals(listOf("2 号位：底花 5 + 软花 2 + 小门清 5 = 12 花 · 1 号位 放冲付 12 分"), s.breakdown)
        assertTrue(s.seats[1].revealed!!.contains(t1("5m")))
        assertEquals(14, s.seats[1].revealed!!.size)
        // 放冲者的牌仍留在其牌河
        assertEquals(listOf(t1("5m")), s.seats[0].discards)
        t.settleAll()
        assertEquals(1, t.v(0).seats.single { it.dealer }.seat)
    }

    @Test fun multipleWinnersOnOneDiscardEachPaidByDiscarder() {
        val t = table(h0 = B + "4z", h1 = C, h2 = A, h3 = S2, draws = "5m", rules = MahjongRules(multiWin = true))
        t.ok(0, "d4z")
        t.ok(1, "d5m")
        assertEquals(setOf(2, 3), t.waiting())
        t.ok(3, "h")
        assertEquals(MahjongPhase.CLAIM, t.v(0).phase)   // 还在等 2 号位表态
        assertEquals(setOf(2), t.waiting())
        t.ok(2, "h")
        val s = t.v(0)
        assertEquals(MahjongPhase.SETTLED, s.phase)
        assertEquals(listOf(2, 3), s.winners)
        assertEquals(1, s.discarder)
        assertEquals(listOf(0, -24, 12, 12), s.lastResults)
        assertEquals(2, s.breakdown.size)
        assertEquals(listOf(0, -24, 12, 12), assertNotNull(t.takeSettlement()).deltas)
        // 一炮多响：放冲者坐庄
        t.settleAll()
        val n = t.v(0)
        assertEquals(1, n.seats.single { it.dealer }.seat)
        assertEquals(1, n.active)
    }

    /** The usual rule: of several who could win on a discard only the first one after the discarder does. */
    @Test fun onlyTheNearestSeatWinsOnOneDiscard() {
        fun thrown() = table(h0 = B + "4z", h1 = C, h2 = A, h3 = S2, draws = "5m").also { it.ok(0, "d4z"); it.ok(1, "d5m") }
        // The nearest says 胡: over at once, nobody asks the other one any more.
        val near = thrown()
        assertEquals(setOf(2, 3), near.waiting())
        near.ok(2, "h")
        assertEquals(MahjongPhase.SETTLED, near.v(0).phase)
        assertEquals(listOf(2), near.v(0).winners)
        assertEquals(listOf(0, -12, 12, 0), near.v(0).lastResults)
        near.settleAll()
        assertEquals(2, near.v(0).seats.single { it.dealer }.seat)
        // The farther one was quicker: the nearest still has the first say.
        val far = thrown()
        far.ok(3, "h")
        assertEquals(MahjongPhase.CLAIM, far.v(0).phase)
        assertEquals(setOf(2), far.waiting())
        val taken = requireNotNull(MahjongTable.decode(far.encode(), Random(1)))
        far.ok(2, "h")
        assertEquals(listOf(2), far.v(0).winners)
        assertEquals(listOf(0, -12, 12, 0), far.v(0).lastResults)
        taken.ok(2, "x")
        assertEquals(listOf(3), taken.v(0).winners)
        assertEquals(listOf(0, -12, 0, 12), taken.v(0).lastResults)
    }

    @Test fun nobodyWaitsForAnAnswerThatNoLongerMatters() {
        // Seat 2 could only 碰 what seat 3 wins on: whatever it says, 胡 comes first.
        val h2 = "2m4m6m8m 1s3s5s7s9s 1p3p 4z4z"
        val h3 = "1m2m3m 4p5p6p 7s8s9s 1z1z1z 4z"
        for (multi in listOf(false, true)) {
            val t = table(h2 = h2, h3 = h3, h1 = D, rules = MahjongRules(multiWin = multi))
            t.ok(0, "d4z")
            assertEquals(setOf(2, 3), t.waiting())
            t.ok(3, "h")
            assertEquals(MahjongPhase.SETTLED, t.v(0).phase)
            assertEquals(listOf(3), t.v(0).winners)
            assertEquals(listOf(-12, 0, 0, 12), t.v(0).lastResults)
        }
    }

    @Test fun withoutAThresholdAnyFinishedHandWins() {
        // 碰 makes it open, and one 软花 is far from the usual four.
        fun play(rules: MahjongRules): MahjongTable {
            val t = table(h0 = B + "3z", h1 = "1m2m3m 4p5p6p 7s8s 3z3z 2m2m 5s", h2 = C, h3 = D, draws = "", rules = rules)
            t.ok(0, "d3z"); t.ok(1, "p"); t.ok(1, "d5s")
            return t
        }
        for ((rules, wins) in listOf(MahjongRules() to false, MahjongRules(threshold = WinThreshold.NONE) to true)) {
            val t = play(rules)
            var guard = 0
            // Whoever is asked passes and throws what they drew, until seat 1 is offered 6s or 9s.
            while (t.v(0).phase != MahjongPhase.SETTLED && guard++ < 200) {
                val s = t.waiting().min()
                val v = t.v(s)
                if (s == 1 && MahjongMove.Win in v.actions) { t.ok(1, "h"); break }
                if (s == 1 && v.lastDiscard in v.waits) assertFalse(wins, "a finished hand has to win without a threshold")
                t.ok(s, requireNotNull(t.timeoutMove(s)))
            }
            if (wins) assertEquals(listOf(1), t.v(0).winners)
        }
    }

    @Test fun winBeatsPengRegardlessOfOrder() {
        val h2 = "2m4m6m8m 1s3s5s7s9s 1p3p 4z4z"
        val h3 = "1m2m3m 4p5p6p 7s8s9s 1z1z1z 4z"
        val t = table(h2 = h2, h3 = h3, h1 = D)
        t.ok(0, "d4z")
        assertEquals(setOf(2, 3), t.waiting())
        assertEquals(listOf(MahjongMove.Peng, MahjongMove.Pass), t.v(2).actions)
        assertEquals(listOf(MahjongMove.Win, MahjongMove.Pass), t.v(3).actions)
        t.ok(2, "p")
        assertEquals(MahjongPhase.CLAIM, t.v(0).phase)
        t.ok(3, "h")
        val s = t.v(0)
        assertEquals(MahjongPhase.SETTLED, s.phase)
        assertEquals(listOf(3), s.winners)
        assertTrue(s.seats[2].melds.isEmpty())
        assertEquals(listOf(-12, 0, 0, 12), s.lastResults)
    }

    @Test fun allPassMovesToNextSeat() {
        val h2 = "2m4m6m8m 1s3s5s7s9s 1p3p 4z4z"
        val t = table(h2 = h2, draws = "3z")
        t.ok(0, "d4z")
        assertEquals(setOf(2), t.waiting())
        t.noChange(2, "d1p")
        t.noChange(1, "x")
        t.noChange(2, "h")
        t.ok(2, "x")
        val v = t.v(1)
        assertEquals(MahjongPhase.TURN, v.phase)
        assertEquals(1, v.active)
        assertEquals(t1("3z"), v.drawn)
    }

    // ---------------------------------------------------------------- 碰 / 杠

    @Test fun pengThenDiscardWithoutDrawing() {
        val h2 = "2m4m6m8m 1s3s5s7s9s 1p3p 4z4z"
        val t = table(h2 = h2)
        t.ok(0, "d4z")
        t.ok(2, "p")
        val v = t.v(2)
        assertEquals(MahjongPhase.TURN, v.phase)
        assertEquals(2, v.active)
        assertNull(v.drawn)
        assertEquals(11, v.myHand.size)
        assertEquals(listOf(Meld(MeldType.PENG, List(3) { t1("4z") }, 0)), v.seats[2].melds)
        assertTrue(t.v(0).seats[0].discards.isEmpty())   // 被碰走的牌不再留在牌河
        assertEquals(setOf(2), t.waiting())
        assertTrue(v.actions.none { it is MahjongMove.Gang || it == MahjongMove.Win })
        t.ok(2, "d1p")
        assertEquals(listOf(t1("1p")), t.v(0).seats[2].discards)
        assertEquals(setOf(3), t.waiting())
    }

    @Test fun pengCannotSelfDrawWithoutDrawing() {
        // 碰之后剩下的牌已是完整的和牌型，但没有摸牌不能自摸
        val h2 = "5p5p 1m2m3m 4m5m6m 7s8s9s 8m8m"
        val t = table(h0 = B + "5p", h1 = E2, h2 = h2)
        t.ok(0, "d5p")
        assertTrue(t.hasAction(2, MahjongMove.Win))   // 放冲可以直接胡
        t.ok(2, "p")
        val v = t.v(2)
        assertTrue(MahjongHands.isWinning(v.myHand, v.seats[2].melds, rules0))
        assertTrue(MahjongMove.Win !in v.actions)
        t.noChange(2, "h")
    }

    @Test fun mingGangDrawsReplacementAndWinsAsGangKai() {
        val h2 = "4z4z4z 1m2m3m 4p5p6p 7s8s9s 5m"
        val t = table(h2 = h2, h1 = D, h3 = E2, tail = "5m")
        t.ok(0, "d4z")
        assertEquals(listOf(MahjongMove.Peng, MahjongMove.Gang(t1("4z")), MahjongMove.Pass), t.v(2).actions)
        t.ok(2, "g4z")
        val v = t.v(2)
        assertEquals(MahjongPhase.TURN, v.phase)
        assertEquals(2, v.active)
        assertEquals(t1("5m"), v.drawn)
        assertEquals(listOf(Meld(MeldType.MING_GANG, List(4) { t1("4z") }, 0)), v.seats[2].melds)
        assertEquals(152 - 53 - 1, v.wallRemaining)
        // 杠开：软花 3（风明杠）≥ 3 花自摸；总花 5 + 3 + 杠开 5
        assertTrue(MahjongMove.Win in v.actions)
        t.ok(2, "h")
        val s = t.v(1)
        assertEquals(listOf(2), s.winners)
        assertEquals(listOf(-13, -13, 39, -13), s.lastResults)
        assertEquals(listOf("3 号位：底花 5 + 软花 3 + 杠开 5 = 13 花 · 每家付 13 分"), s.breakdown)
    }

    @Test fun anGangAtStartAndPrivacy() {
        val t = table(h0 = "1m1m1m1m 3m5m7m9m 2s4s6s8s 2p 4p", h1 = E2, tail = "6p")
        val v = t.v(0)
        assertTrue(MahjongMove.Gang(t1("1m")) in v.actions)
        assertEquals(1, v.actions.count { it is MahjongMove.Gang })
        t.noChange(0, "g3m")
        t.noChange(1, "g1m")
        t.ok(0, "g1m")
        val own = t.v(0)
        assertEquals(listOf(Meld(MeldType.AN_GANG, List(4) { t1("1m") }, -1)), own.seats[0].melds)
        assertEquals(t1("6p"), own.drawn)
        assertEquals(10, own.myHand.size)
        assertEquals(11, own.seats[0].handCount)
        assertEquals(MahjongPhase.TURN, own.phase)
        // 他人只看到 1 张
        for (viewer in listOf(1, 2, 3, DealSession.PUBLIC)) {
            val other = t.v(viewer)
            assertEquals(listOf(Meld(MeldType.AN_GANG, listOf(t1("1m")), -1)), other.seats[0].melds)
            assertEquals(11, other.seats[0].handCount)
        }
    }

    @Test fun buGangAfterPeng() {
        val h2 = "2m4m6m8m 1s3s5s7s9s 1p3p 4z4z"
        val t = table(h2 = h2, h1 = D, h3 = E2, draws = "1z 2z 3z 4z", tail = "5s")
        t.ok(0, "d4z")
        t.ok(2, "p")
        t.ok(2, "d1p")
        // 3、0、1 号位依次摸牌打出，没人要
        for (seat in listOf(3, 0, 1)) {
            val tile = assertNotNull(t.v(seat).drawn)
            t.ok(seat, "d" + tile.encode())
        }
        val v = t.v(2)
        assertEquals(t1("4z"), v.drawn)
        assertEquals(MahjongMove.Gang(t1("4z")), v.actions.filterIsInstance<MahjongMove.Gang>().single())
        t.ok(2, "g4z")
        val after = t.v(2)
        assertEquals(listOf(Meld(MeldType.BU_GANG, List(4) { t1("4z") }, -1)), after.seats[2].melds)
        assertEquals(t1("5s"), after.drawn)
        assertEquals(MahjongPhase.TURN, after.phase)
        assertEquals(2, after.active)
        assertEquals(10, after.myHand.size)
    }

    @Test fun noGangWhenWallIsEmpty() {
        var reached = 0
        for (seed in 1..20) {
            val t = MahjongTable(rules0, Random(seed))
            var guard = 0
            while (t.v(0).phase != MahjongPhase.SETTLED && guard++ < 1000) {
                val v = t.v(0)
                if (v.phase == MahjongPhase.TURN && v.wallRemaining == 0) {
                    reached++
                    for (viewer in 0..3) assertTrue(t.v(viewer).actions.none { it is MahjongMove.Gang })
                }
                for (s in t.waiting()) t.ok(s, assertNotNull(t.timeoutMove(s)))
            }
        }
        assertTrue(reached > 0)
    }

    @Test fun noGangStraightAfterPeng() {
        // 2 号位手里有 4 张 2m，又有 3 张 4z：碰完必须先打一张，暗杠、补杠都要等下次摸牌
        val h2 = "4z4z4z 2m2m2m2m 2s4s6s 8s9s 3p"
        val t = table(h2 = h2, h1 = D, h3 = E2)
        t.ok(0, "d4z")
        t.ok(2, "p")
        assertTrue(t.v(2).actions.all { it is MahjongMove.Discard })
        t.noChange(2, "g2m")
        t.noChange(2, "g4z")
    }

    @Test fun addedKongCannotBeRobbed() {
        // 3 号位听 2p、5p，放过第一张 5p；2 号位碰了以后补杠第四张，不给任何人胡
        val h2 = "5p5p 2m4m6m8m 1s3s5s7s9s 1p3p"
        val h3 = "1m2m3m 4m5m6m 7s8s9s 3p4p 2z2z"
        val t = table(h0 = B + "5p", h1 = E2, h2 = h2, h3 = h3, draws = "3z 3z 4z 5p", tail = "1z")
        t.ok(0, "d5p")
        assertTrue(t.hasAction(3, MahjongMove.Win))
        t.ok(3, "x")
        t.ok(2, "p")
        t.ok(2, "d1p")
        for (seat in listOf(3, 0, 1)) {
            t.ok(seat, "d" + assertNotNull(t.v(seat).drawn).encode())
            if (t.v(0).phase == MahjongPhase.CLAIM) for (s in t.waiting()) t.ok(s, "x")
        }
        t.ok(2, "g5p")
        assertEquals(MahjongPhase.TURN, t.v(0).phase)
        assertEquals(setOf(2), t.waiting())
        assertEquals(t1("1z"), t.v(2).drawn)
    }

    @Test fun winOnFlowerReplacementIsGangKai() {
        val t = table(draws = "1d", tail = "5m")
        t.ok(0, "d4z")
        t.ok(1, "h")
        assertEquals(listOf("2 号位：底花 5 + 硬花 1 + 软花 2 + 小门清 5 + 杠开 5 = 18 花 · 每家付 18 分"), t.v(0).breakdown)
    }

    @Test fun matchingDiceAreNotMarkedWhenBaoziIsOff() {
        assertTrue(table(dice = listOf(4, 4)).v(0).baozi)
        assertFalse(table(dice = listOf(4, 4), rules = MahjongRules(baozi = false)).v(0).baozi)
    }

    @Test fun viewMarksTheNewestDiscardAndTheWinningTile() {
        val t = table(h2 = "2m4m6m8m 1s3s5s7s9s 1p3p 4z4z", draws = "3z")
        assertEquals(-1, t.v(0).latest)
        t.ok(0, "d4z")
        assertEquals(0, t.v(3).latest)
        t.ok(2, "p")
        assertEquals(-1, t.v(3).latest)      // 被碰走的牌不在任何牌河里
        t.ok(2, "d1p")
        assertEquals(2, t.v(0).latest)
        val w = table(draws = "5m")
        w.ok(0, "d4z")
        assertNull(w.v(1).winTile)
        w.ok(1, "h")
        assertEquals(t1("5m"), w.v(3).winTile)
    }

    @Test fun myFlowersAndWhetherACountApplies() {
        val t = table(h1 = E2, h2 = "5p5p 2z2z2z 1m2m 4s5s6s 9s9s 1d", tail = "8m", h0 = B + "5p")
        var v = t.v(2)
        assertEquals(3, v.myFlowers)         // 红中 1 + 风暗刻 2
        assertTrue(v.thresholdFree)          // 还没碰过
        t.ok(0, "d5p")
        t.ok(2, "p")
        v = t.v(2)
        assertEquals(3, v.myFlowers)
        assertFalse(v.thresholdFree)
        assertTrue(t.v(0).thresholdFree)
    }

    @Test fun aWaitThatCannotWinIsMarkedAndNoFreeWinIsPromised() {
        val t = table(h0 = B + "7p", h1 = E2, h2 = "7p7p 1m2m3m 4m5m6m 2p2p 1z1z 9m", h3 = D, draws = "1z")
        t.ok(0, "d7p")
        t.ok(2, "p")
        t.ok(2, "d9m")
        val v = t.v(2)
        assertEquals("花 0 · 大门清：胡时仍无花才不限花数", v.flowerLine)
        assertEquals("听牌：二筒、东风（花不够）", v.waitLine)
        // Two 硬花 and the 风暗刻 are enough to draw it oneself (4 花), not to take it from another (3 花).
        val flowered = v.copy(seats = v.seats.map { if (it.seat == 2) it.copy(flowers = tiles("1a2a")) else it })
        assertEquals("仅自摸", flowered.waitNote(t1("1z")))
        assertEquals("花 0 · 门清，胡牌不限花数", t.v(0).flowerLine)
        // The table agrees: the marked tile offers no 胡.
        t.ok(3, "d1z")
        assertFalse(t.hasAction(2, MahjongMove.Win))
    }

    // ---------------------------------------------------------------- 起胡

    /**
     * 2 号位碰 5p 后听 8m。flowers 张花来自开局（硬花）；[viaDiscard] 时 8m 由 1 号位打出，否则 2 号位自己摸到。
     * 返回 2 号位此刻能否 Win。
     */
    private fun canWinAfterPeng(rules: MahjongRules, flowers: Int, viaDiscard: Boolean): Boolean {
        val real = listOf("5p", "5p", "1m", "2m", "3m", "4m", "5m", "6m", "7s", "8s", "9s", "8m", "9m")
        val swapped = real.dropLast(flowers)
        val back = real.takeLast(flowers)
        val flowerTiles = listOf("1a", "2a", "3a").take(flowers)
        val h2 = (swapped + flowerTiles).joinToString("")
        val t = table(
            h0 = B + "5p", h1 = D, h2 = h2, h3 = E2,
            draws = "2z 3z " + (if (viaDiscard) "8m" else "1z") + " " + (if (viaDiscard) "" else "8m"),
            tail = back.joinToString(" "), rules = rules,
        )
        t.ok(0, "d5p")
        t.ok(2, "p")
        t.ok(2, "d9m")
        // 3 号位、0 号位、1 号位依次摸牌打出；自摸时轮到 2 号位摸 8m，放冲时 1 号位打出 8m
        for (seat in listOf(3, 0)) {
            val tile = assertNotNull(t.v(seat).drawn)
            t.ok(seat, "d" + tile.encode())
        }
        return if (viaDiscard) {
            t.ok(1, "d8m")
            t.hasAction(2, MahjongMove.Win)
        } else {
            t.ok(1, "d" + assertNotNull(t.v(1).drawn).encode())
            assertEquals(t1("8m"), t.v(2).drawn)
            t.hasAction(2, MahjongMove.Win)
        }
    }

    @Test fun thresholdThreeFourNeedsHardAndSoftFlowers() {
        val r = MahjongRules(threshold = WinThreshold.THREE_FOUR)
        assertFalse(canWinAfterPeng(r, 1, false))
        assertFalse(canWinAfterPeng(r, 2, false))
        assertTrue(canWinAfterPeng(r, 3, false))
        // 放冲要 4 花
        assertFalse(canWinAfterPeng(r, 3, true))
        // 一朵花都没有：只碰过数牌仍是大门清，不受门槛限制
        assertTrue(canWinAfterPeng(r, 0, false))
        assertTrue(canWinAfterPeng(r, 0, true))
    }

    @Test fun thresholdTwoThree() {
        val r = MahjongRules(threshold = WinThreshold.TWO_THREE)
        assertFalse(canWinAfterPeng(r, 1, false))
        assertTrue(canWinAfterPeng(r, 2, false))
        assertTrue(canWinAfterPeng(r, 3, false))
        assertFalse(canWinAfterPeng(r, 2, true))
        assertTrue(canWinAfterPeng(r, 3, true))
    }

    @Test fun menQingIgnoresThresholds() {
        // 1 号位只有 1 朵花、没有风刻（硬花 + 软花 = 1，不到 3/4），但小门清不受起胡限制
        val h1 = "1m2m3m 2m3m4m 4p5p6p 7s8s9s 1a"
        val self = table(h1 = h1, tail = "5m", draws = "5m")
        self.ok(0, "d4z")
        assertTrue(self.hasAction(1, MahjongMove.Win))
        self.ok(1, "h")
        assertEquals(listOf(-11, 33, -11, -11), self.v(0).lastResults)
        val ron = table(h0 = B + "5m", h1 = h1, tail = "5m")
        ron.ok(0, "d5m")
        assertEquals(listOf(MahjongMove.Win, MahjongMove.Pass), ron.v(1).actions)
        ron.ok(1, "h")
        assertEquals(listOf(-11, 11, 0, 0), ron.v(0).lastResults)
    }

    // ---------------------------------------------------------------- 豹子 与 封顶

    private fun sevenPairsTable(rules: MahjongRules, dice: List<Int>): MahjongTable {
        // 1 号位开局 11 张花（硬花 11，七对翻倍为 22）+ 2 张真牌，其余从牌尾补齐 1m1m2m2m3m3m4m4m5m5m6m6m7m，摸 7m 自摸
        val flowers = "1d1d1d1d 2d2d2d2d 3d3d3d"
        val pairs = tiles("1m1m 2m2m 3m3m 4m4m 5m5m 6m6m 7m")
        val h1 = "1m1m" + flowers
        val tail = Tile.encodeAll(pairs.drop(2))
        return table(h1 = h1, tail = tail, draws = "7m", rules = rules, dice = dice)
    }

    @Test fun baoziDoublesAndCapLimitsEachPayment() {
        // 5 + 硬花 22 + 七对 15 + 清一色 10 = 52
        val plain = sevenPairsTable(rules0, listOf(1, 2))
        plain.ok(0, "d4z"); plain.ok(1, "h")
        assertEquals(listOf(-52, 156, -52, -52), plain.v(0).lastResults)
        val baozi = sevenPairsTable(rules0, listOf(3, 3))
        assertTrue(baozi.v(0).baozi)
        baozi.ok(0, "d4z"); baozi.ok(1, "h")
        assertEquals(listOf(-104, 312, -104, -104), baozi.v(0).lastResults)
        assertTrue(baozi.v(0).breakdown.single().contains("豹子"))
        val noBaozi = sevenPairsTable(MahjongRules(baozi = false), listOf(3, 3))
        noBaozi.ok(0, "d4z"); noBaozi.ok(1, "h")
        assertEquals(listOf(-52, 156, -52, -52), noBaozi.v(0).lastResults)
        val capped = sevenPairsTable(MahjongRules(capFlowers = 50, pointPerFlower = 2), listOf(1, 2))
        capped.ok(0, "d4z"); capped.ok(1, "h")
        assertEquals(listOf(-100, 300, -100, -100), capped.v(0).lastResults)
        assertTrue(capped.v(0).breakdown.single().contains("封顶 50 花"))
        assertTrue(capped.v(0).breakdown.single().contains("硬花 11×2"))
        val both = sevenPairsTable(MahjongRules(capFlowers = 50), listOf(6, 6))
        both.ok(0, "d4z"); both.ok(1, "h")
        assertEquals(listOf(-100, 300, -100, -100), both.v(0).lastResults)
        for (x in listOf(plain, baozi, noBaozi, capped, both)) assertZeroSum(x.v(0).lastResults)
    }

    @Test fun sevenPairsSwitchAtTable() {
        val h1 = "1m1m 3m3m 5p5p 7p7p 2s2s 9s9s 1z"
        for (on in listOf(true, false)) {
            val t = table(h1 = h1, draws = "1z", rules = MahjongRules(sevenPairs = on))
            t.ok(0, "d4z")
            assertEquals(on, t.hasAction(1, MahjongMove.Win))
        }
        // 这手牌既是七对也能按普通型胡：关掉七对后按普通型计 31 花
        val off = sevenPairsTable(MahjongRules(sevenPairs = false), listOf(1, 2))
        off.ok(0, "d4z"); off.ok(1, "h")
        assertEquals(listOf(-31, 93, -31, -31), off.v(0).lastResults)
    }

    // ---------------------------------------------------------------- 荒庄

    @Test fun exhaustedWallKeepsDealer() {
        val t = MahjongTable(rules0, Random(7))
        val dealer = t.v(0).seats.single { it.dealer }.seat
        var guard = 0
        while (t.v(0).phase != MahjongPhase.SETTLED && guard++ < 1000) {
            for (s in t.waiting()) t.ok(s, assertNotNull(t.timeoutMove(s)))
        }
        val v = t.v(0)
        assertEquals(MahjongPhase.SETTLED, v.phase)
        assertTrue(v.winners.isEmpty())
        assertEquals(0, v.wallRemaining)
        assertEquals(listOf(0, 0, 0, 0), v.lastResults)
        assertTrue(v.breakdown.isEmpty())
        // 荒庄时所有人亮牌
        assertTrue(v.seats.all { it.revealed != null })
        val hr = assertNotNull(t.takeSettlement())
        assertEquals(listOf(0, 0, 0, 0), hr.deltas)
        assertTrue(hr.summary.contains("荒庄"))
        assertEquals(listOf(0, 0, 0, 0), (0..3).map { t.balance(it) })
        t.settleAll()
        val n = t.v(0)
        assertEquals(2, n.hand)
        assertEquals(dealer, n.seats.single { it.dealer }.seat)
        assertEquals(dealer, n.active)
        assertEquals(MahjongPhase.TURN, n.phase)
    }

    // ---------------------------------------------------------------- 隐私

    @Test fun otherHandsStayHidden() {
        val t = table(h1 = A, draws = "5m")
        t.ok(0, "d4z")
        val hands = (0..3).map { t.buildView(it).let { v -> v.myHand + listOfNotNull(v.drawn) } }
        for (viewer in listOf(DealSession.PUBLIC, 0, 1, 2, 3)) {
            val text = t.view(viewer)
            val v = requireNotNull(MahjongViewCodec.decode(text))
            if (viewer == DealSession.PUBLIC) {
                assertTrue(v.myHand.isEmpty() && v.drawn == null && v.actions.isEmpty() && v.waits.isEmpty())
            }
            assertTrue(v.seats.all { it.revealed == null })
            for (o in 0..3) {
                if (o == viewer) continue
                assertEquals(hands[o].size, v.seats[o].handCount)
                val theirs = Tile.encodeAll(t.buildView(o).myHand)
                assertFalse(text.contains(theirs), "viewer $viewer sees hand of $o")
            }
        }
        assertTrue(t.v(2).actions.isEmpty() && t.v(3).actions.isEmpty())
    }

    @Test fun waitsOnlyForSelf() {
        val t = table()
        assertEquals(listOf(t1("5m")), t.v(1).waits)
        assertTrue(t.v(0).waits.isEmpty())      // 庄家 14 张
        assertTrue(t.v(DealSession.PUBLIC).waits.isEmpty())
        t.ok(0, "d4z")
        assertTrue(t.v(0).waits.isEmpty())      // 打完后 13 张但不听
        assertTrue(t.v(1).waits.isEmpty())      // 1 号位摸了牌，14 张
        val c = table(h0 = B + "5m")
        c.ok(0, "d5m")
        assertEquals(listOf(t1("5m")), c.v(1).waits)    // 等待表态时也能看到听牌
    }

    // ---------------------------------------------------------------- 超时 / 非法动作

    @Test fun timeoutMoves() {
        val t = table(draws = "2z")
        // 庄家首轮没有摸牌：打手中最右一张
        assertEquals("d" + t.v(0).myHand.last().encode(), t.timeoutMove(0))
        assertNull(t.timeoutMove(1))
        assertNull(t.timeoutMove(9))
        t.ok(0, assertNotNull(t.timeoutMove(0)))
        // 刚摸的牌存在则打出它
        assertEquals("d2z", t.timeoutMove(1))
        assertNull(t.timeoutMove(0))
        t.ok(1, "d2z")
        val c = table(h2 = "2m4m6m8m 1s3s5s7s9s 1p3p 4z4z")
        c.ok(0, "d4z")
        assertEquals("x", c.timeoutMove(2))
        assertNull(c.timeoutMove(1))
        c.ok(2, "x")
        val s = table(draws = "5m")
        s.ok(0, "d4z"); s.ok(1, "h")
        assertEquals("n", s.timeoutMove(2))
        s.ok(2, "n")
        assertNull(s.timeoutMove(2))
    }

    @Test fun illegalMovesChangeNothing() {
        val t = table()
        t.noChange(0, "d9z")
        t.noChange(0, "h")
        t.noChange(0, "p")
        t.noChange(0, "x")
        t.noChange(0, "n")
        t.noChange(0, "g1m")
        t.noChange(0, "zzz")
        t.noChange(0, "")
        t.noChange(4, "d4z")
        t.noChange(-1, "d4z")
        t.noChange(1, "d1z")
        t.ok(0, "d4z")
        t.noChange(0, "d3m")
        t.noChange(1, "x")
        t.noChange(1, "n")
    }

    @Test fun adjustBalance() {
        val t = table()
        assertTrue(t.adjustBalance(2, -30))
        assertEquals(-30, t.balance(2))
        assertEquals(1, t.revision)
        assertFalse(t.adjustBalance(4, 5))
        assertEquals(DealSession.PUBLIC, -1)
    }

    // ---------------------------------------------------------------- 存档 / 视图编码

    @Test fun encodeDecodeRoundTripThroughAWholeGame() {
        val t = MahjongTable(rules0.copy(capFlowers = 100, pointPerFlower = 5), Random(11))
        val ai = Random(5)
        var steps = 0
        var hands = 0
        while (hands < 3 && steps++ < 4000) {
            val text = t.encode()
            val r = assertNotNull(MahjongTable.decode(text, Random(1)), "decode failed at step $steps")
            assertEquals(text, r.encode())
            for (viewer in listOf(DealSession.PUBLIC, 0, 1, 2, 3)) {
                assertEquals(t.view(viewer), r.view(viewer))
                val view = assertNotNull(MahjongViewCodec.decode(t.view(viewer)))
                assertEquals(t.view(viewer), view.encode())
            }
            assertEquals(t.waiting(), r.waiting())
            val seat = t.waiting().first()
            val move = assertNotNull(t.computerMove(seat, steps % 3, ai))
            t.ok(seat, move)
            if (t.takeSettlement() != null) hands++
        }
        assertTrue(hands >= 3, "did not finish enough hands")
    }

    @Test fun decodeRejectsGarbageAndTampering() {
        val t = table(draws = "5m")
        val text = t.encode()
        assertNull(MahjongTable.decode("", Random(1)))
        assertNull(MahjongTable.decode("garbage", Random(1)))
        assertNull(MahjongTable.decode(text.substringBeforeLast('|'), Random(1)))
        assertNull(MahjongTable.decode(text + "|1", Random(1)))
        assertNull(MahjongTable.decode(text.replace("MJT1", "MJT2"), Random(1)))
        val fields = text.split('|').toMutableList()
        val wallIndex = 8
        val wall = fields[wallIndex].chunked(2)
        // 换一下顺序仍是合法牌墙
        fields[wallIndex] = (wall.drop(1) + wall.take(1)).joinToString("")
        assertNotNull(MahjongTable.decode(fields.joinToString("|"), Random(1)))
        // 少一张、重复一张
        fields[wallIndex] = wall.drop(1).joinToString("")
        assertNull(MahjongTable.decode(fields.joinToString("|"), Random(1)))
        val j = wall.indexOfFirst { it != wall[0] }
        fields[wallIndex] = (listOf(wall[j]) + wall.drop(1)).joinToString("")
        assertNull(MahjongTable.decode(fields.joinToString("|"), Random(1)))
        val view = t.view(1)
        assertNull(MahjongViewCodec.decode(""))
        assertNull(MahjongViewCodec.decode(view.substringBeforeLast('|')))
        assertNull(MahjongViewCodec.decode(view + "|x"))
        assertNull(MahjongViewCodec.decode("DZV1|x"))
    }

    @Test fun revisionAdvancesOnEveryChange() {
        val t = table(draws = "5m")
        var rev = t.revision
        t.ok(0, "d4z"); assertEquals(rev + 1, t.revision); rev = t.revision
        t.ok(1, "h"); assertEquals(rev + 1, t.revision); rev = t.revision
        t.ok(0, "n"); assertEquals(rev + 1, t.revision)
        assertEquals(t.revision, t.v(0).revision)
    }

    // ---------------------------------------------------------------- 电脑

    @Test fun computersNeverStallOrPlayIllegallyAndEveryHandIsZeroSum() {
        var handsPlayed = 0
        var wins = 0
        var drawn = 0
        for (round in 0 until 5) {
            val rules = MahjongRules(
                threshold = if (round % 2 == 0) WinThreshold.THREE_FOUR else WinThreshold.TWO_THREE,
                sevenPairs = round != 3,
                capFlowers = if (round == 4) 50 else 0,
            )
            val t = MahjongTable(rules, Random(100 + round))
            val ai = Random(round)
            val levels = listOf(round % 3, (round + 1) % 3, (round + 2) % 3, 2)
            var steps = 0
            var lastHand = 1
            while (handsPlayed < 40 * (round + 1) && steps++ < 200_000) {
                val waiting = t.waiting()
                assertTrue(waiting.isNotEmpty(), "nobody to move")
                for (seat in waiting.toList()) {
                    if (seat !in t.waiting()) continue
                    val level = levels[seat]
                    val view = t.buildView(seat)
                    val move = MahjongComputer.decide(view, level, ai)
                    assertNotNull(move, "no decision for $seat in ${view.phase}")
                    assertTrue(move in view.actions, "illegal computer move $move for $seat in ${view.phase}")
                    val text = assertNotNull(t.computerMove(seat, level, ai))
                    assertTrue(t.act(seat, text), "computerMove $text rejected")
                }
                val v = t.v(0)
                if (v.phase == MahjongPhase.SETTLED) {
                    val hr = assertNotNull(t.takeSettlement())
                    assertEquals(lastHand, hr.hand)
                    assertZeroSum(hr.deltas)
                    assertEquals(0, (0..3).sumOf { t.balance(it) })
                    assertEquals(hr.deltas, v.lastResults)
                    handsPlayed++
                    if (v.winners.isEmpty()) drawn++ else wins++
                    assertTrue(v.log.size <= 12)
                    lastHand++
                }
            }
            assertTrue(handsPlayed >= 40 * (round + 1), "round $round stalled after $steps steps")
        }
        assertTrue(handsPlayed >= 200)
        assertTrue(wins > 0, "computers never won a hand")
        assertEquals(handsPlayed, wins + drawn)
    }

    @Test fun computerDecisionsAreInActionsAtEveryLevel() {
        val t = MahjongTable(rules0, Random(9))
        val ai = Random(2)
        var steps = 0
        var hands = 0
        while (hands < 10 && steps++ < 20000) {
            for (seat in t.waiting().toList()) {
                for (level in 0..2) {
                    val view = t.buildView(seat)
                    val move = assertNotNull(MahjongComputer.decide(view, level, ai))
                    assertTrue(move in view.actions)
                }
                val view = t.buildView(seat)
                if (view.phase == MahjongPhase.SETTLED) hands++
                t.ok(seat, assertNotNull(t.computerMove(seat, 1, ai)))
            }
        }
        assertTrue(hands >= 10)
        // 没有可做的事时没有决定；PUBLIC 没有动作
        assertNull(MahjongComputer.decide(t.buildView(DealSession.PUBLIC), 1, ai))
        val seat = (0..3).first { it !in t.waiting() }
        assertNull(t.computerMove(seat, 1, ai))
    }

    @Test fun computerTakesTheWinAndEasyKongs() {
        val t = table(draws = "5m")
        t.ok(0, "d4z")
        assertEquals(MahjongMove.Win, MahjongComputer.decide(t.buildView(1), 0, Random(1)))
        assertEquals(MahjongMove.Win, MahjongComputer.decide(t.buildView(1), 2, Random(1)))
        val g = table(h0 = "1m1m1m1m 3m5m7m9m 2s4s6s8s 2p 4p", h1 = E2, tail = "6p")
        assertEquals(MahjongMove.Gang(t1("1m")), MahjongComputer.decide(g.buildView(0), 1, Random(1)))
        assertTrue(MahjongComputer.decide(g.buildView(0), 0, Random(1)) is MahjongMove.Discard)
    }
}
