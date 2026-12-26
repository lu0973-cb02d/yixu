package com.kc.board.shared.deal.mahjong

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun tiles(text: String): List<Tile> =
    requireNotNull(Tile.decodeAll(text.replace(" ", ""))) { "bad tiles: $text" }

private fun tile(text: String): Tile = requireNotNull(Tile.decode(text))

private fun peng(t: String, from: Int = 1) = Meld(MeldType.PENG, List(3) { tile(t) }, from)
private fun ming(t: String, from: Int = 1) = Meld(MeldType.MING_GANG, List(4) { tile(t) }, from)
private fun bu(t: String) = Meld(MeldType.BU_GANG, List(4) { tile(t) }, -1)
private fun an(t: String) = Meld(MeldType.AN_GANG, List(4) { tile(t) }, -1)

private val rules = MahjongRules()
private val noSeven = MahjongRules(sevenPairs = false)

class MahjongHandsTest {

    private fun score(
        hand: String, melds: List<Meld> = emptyList(), flowers: Int = 0, self: Boolean = true,
        kai: Boolean = false, win: Tile? = null, r: MahjongRules = rules,
    ) = MahjongHands.score(tiles(hand), melds, flowers, self, kai, win, r)

    // ---------------------------------------------------------------- 判胡

    @Test fun standardWins() {
        assertTrue(MahjongHands.isWinning(tiles("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m5m"), emptyList(), rules))
        // 顺子 + 刻子 + 连续牌的多种拆法
        assertTrue(MahjongHands.isWinning(tiles("1m1m1m2m2m2m3m3m3m 4p5p6p 7s7s"), emptyList(), rules))
        assertTrue(MahjongHands.isWinning(tiles("1m2m3m4m5m6m7m8m9m 2p2p 3p3p3p"), emptyList(), rules))
        // 风牌不能成顺子
        assertFalse(MahjongHands.isWinning(tiles("1m2m3m 4p5p6p 7s8s9s 1z2z3z 5m5m"), emptyList(), rules))
        // 数牌不能跨花色/跨 9-1 成顺子
        assertFalse(MahjongHands.isWinning(tiles("8m9m1p 4p5p6p 7s8s9s 1z1z1z 5m5m"), emptyList(), rules))
        // 张数不对、没有将、含花牌
        assertFalse(MahjongHands.isWinning(tiles("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m"), emptyList(), rules))
        assertFalse(MahjongHands.isWinning(tiles("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m6m"), emptyList(), rules))
        assertFalse(MahjongHands.isWinning(tiles("1m2m3m 4p5p6p 7s8s9s 1z1z1z 1d1d"), emptyList(), rules))
    }

    @Test fun winningWithMelds() {
        val melds = listOf(peng("5p"), an("7s"))
        assertTrue(MahjongHands.isWinning(tiles("1m2m3m 4m5m6m 2z2z"), melds, rules))
        assertFalse(MahjongHands.isWinning(tiles("1m2m3m 4m5m6m 2z3z"), melds, rules))
        // 暗牌张数必须与副露数匹配
        assertFalse(MahjongHands.isWinning(tiles("1m2m3m 4m5m6m 2z2z"), listOf(peng("5p")), rules))
        // 四组副露：单吊将牌
        assertTrue(MahjongHands.isWinning(tiles("9s9s"), listOf(peng("1m"), peng("2m"), peng("3m"), ming("4m")), rules))
    }

    @Test fun sevenPairsSwitchAndMelds() {
        val seven = tiles("1m1m 3m3m 5p5p 7p7p 2s2s 9s9s 1z1z")
        assertTrue(MahjongHands.isWinning(seven, emptyList(), rules))
        assertFalse(MahjongHands.isWinning(seven, emptyList(), noSeven))
        // 有副露时七对不成立（同样张数不可能，但暗牌数可以凑出 14−3k 的对子）
        assertFalse(MahjongHands.isWinning(tiles("1m1m 3m3m 5p5p 7p7p 2s2s"), listOf(peng("9s")), rules))
        // 四张相同算两对
        assertTrue(MahjongHands.isWinning(tiles("1m1m1m1m 3m3m 5p5p 7p7p 2s2s 9s9s"), emptyList(), rules))
        // 七对型不能多出单张
        assertFalse(MahjongHands.isWinning(tiles("1m1m 3m3m 5p5p 7p7p 2s2s 9s9s 1z2z"), emptyList(), rules))
    }

    // ---------------------------------------------------------------- 听牌

    @Test fun waits() {
        assertEquals(tiles("5m"), MahjongHands.waits(tiles("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m"), emptyList(), rules))
        // 双面 + 对碰
        assertEquals(tiles("1p4p"), MahjongHands.waits(tiles("1m2m3m 4m5m6m 7m8m9m 1p1p2p3p"), emptyList(), rules))
        // 边张/嵌张
        assertEquals(tiles("3m"), MahjongHands.waits(tiles("1m2m 4p5p6p 7s8s9s 1z1z1z 5m5m"), emptyList(), rules))
        assertEquals(tiles("2m"), MahjongHands.waits(tiles("1m3m 4p5p6p 7s8s9s 1z1z1z 5m5m"), emptyList(), rules))
        // 有副露：10 张暗牌
        assertEquals(tiles("2z3z"), MahjongHands.waits(tiles("1m2m3m 4m5m6m 2z2z3z3z"), listOf(peng("5p")), rules))
        // 暗牌张数不是 13−3k：没有听牌
        assertTrue(MahjongHands.waits(tiles("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m5m"), emptyList(), rules).isEmpty())
        // 手里已有 4 张的牌不再可胡
        assertTrue(MahjongHands.waits(tiles("1m1m1m1m 2m3m 4p5p6p 7s8s9s 5m"), emptyList(), rules).none { it == tile("1m") })
        // 七对听牌与开关
        val seven = tiles("1m1m 3m3m 5p5p 7p7p 2s2s 9s9s 1z")
        assertEquals(tiles("1z"), MahjongHands.waits(seven, emptyList(), rules))
        assertTrue(MahjongHands.waits(seven, emptyList(), noSeven).isEmpty())
        // 听牌只含非花牌
        assertTrue(MahjongHands.waits(seven, emptyList(), rules).none { it.isFlower })
        // 单吊（四组副露）
        assertEquals(tiles("9s"), MahjongHands.waits(tiles("9s"), listOf(peng("1m"), peng("2m"), peng("3m"), ming("4m")), rules))
    }

    // ---------------------------------------------------------------- 花数

    @Test fun plainWinWithPengAndFlowers() {
        val s = assertNotNull(score("1m2m3m 4m5m6m 7s8s9s 2z2z", listOf(peng("5p")), flowers = 2))
        assertEquals(2, s.hard); assertEquals(0, s.soft); assertTrue(s.extras.isEmpty())
        assertEquals(7, s.total); assertEquals(2, s.qualifying); assertFalse(s.menQing)
    }

    @Test fun nonWinningScoresNull() {
        assertNull(score("1m2m3m 4p5p6p 7s8s9s 1z2z3z 5m5m"))
        assertNull(score("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m"))
    }

    @Test fun daMenQing() {
        val s = assertNotNull(score("1m2m3m 4p5p6p 7s8s9s 2p2p2p 5m5m"))
        assertEquals(listOf("大门清" to 10), s.extras)
        assertEquals(15, s.total)
        assertTrue(s.menQing)
        // 放冲时胡的牌是风牌：这副刻子不算暗刻
        val r = assertNotNull(score("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m5m", self = false, win = tile("1z")))
        assertEquals(1, r.soft); assertEquals(11, r.total)
        val r2 = assertNotNull(score("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m5m", self = false, win = tile("5m")))
        assertEquals(2, r2.soft)
    }

    /** 大门清 is "无花、可碰但不能有风碰和杠": open plain 碰 keep it; anything that counts a 花 loses it. */
    @Test fun daMenQingAllowsPlainPengOnly() {
        val hand = "1m2m3m 4m5m6m 7s8s9s 2p2p"
        val plain = assertNotNull(score(hand, listOf(peng("7p"))))
        assertEquals(listOf("大门清" to 10), plain.extras)
        assertTrue(plain.menQing)
        for (m in listOf(peng("1z"), ming("7p"), bu("7p"), an("7p"))) {
            assertTrue(assertNotNull(score(hand, listOf(m))).extras.none { it.first == "大门清" })
        }
        // 手中风暗刻也是花
        val hidden = assertNotNull(score("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m5m"))
        assertEquals(listOf("小门清" to 5), hidden.extras)
        assertEquals(12, hidden.total)
        assertEquals(3, MahjongHands.flowersHeld(tiles("1z1z1z 5m"), listOf(peng("2z")), 0))
        assertEquals(1, MahjongHands.flowersHeld(tiles("1z1z 5m"), listOf(peng("5p")), 1))
    }

    @Test fun xiaoMenQing() {
        // 有花：小门清
        val withFlower = assertNotNull(score("1m2m3m 4p5p6p 7s8s9s 1z1z1z 5m5m", flowers = 1))
        assertEquals(listOf("小门清" to 5), withFlower.extras)
        assertEquals(13, withFlower.total)
        assertTrue(withFlower.menQing)
        // 暗杠不破门清，但不再是大门清
        val withAnGang = assertNotNull(score("1m2m3m 4m5m6m 7s8s9s 2z2z", listOf(an("7p"))))
        assertEquals(listOf("小门清" to 5), withAnGang.extras)
        assertEquals(2, withAnGang.soft)
        assertEquals(12, withAnGang.total)
        assertTrue(withAnGang.menQing)
        // 碰/明杠/补杠都破门清
        for (m in listOf(peng("7p"), ming("7p"), bu("7p"))) {
            val s = assertNotNull(score("1m2m3m 4m5m6m 7s8s9s 2z2z", listOf(m), flowers = 1))
            assertFalse(s.menQing)
            assertTrue(s.extras.none { it.first.endsWith("门清") })
        }
    }

    @Test fun hunYiSeAndQingYiSe() {
        val hun = assertNotNull(score("1m2m3m 4m5m6m 7m8m9m 2z2z2z 5m5m", flowers = 1))
        assertEquals(listOf("小门清" to 5, "混一色" to 5), hun.extras)
        assertEquals(1 + 2 + 5 + 5 + 5, hun.total)
        val qing = assertNotNull(score("1m2m3m 4m5m6m 7m8m9m 2m3m4m 5m5m"))
        assertEquals(listOf("大门清" to 10, "清一色" to 10), qing.extras)
        assertEquals(25, qing.total)
        // 副露里的牌也计入花色
        val open = assertNotNull(score("1m2m3m 4m5m6m 7m8m9m 5m5m", listOf(peng("9m")), flowers = 1))
        assertEquals(listOf("清一色" to 10), open.extras)
        val openHun = assertNotNull(score("1m2m3m 4m5m6m 7m8m9m 5m5m", listOf(peng("1z"))))
        assertEquals(listOf("混一色" to 5), openHun.extras)
        assertEquals(1, openHun.soft)
        // 两种数牌不算
        val two = assertNotNull(score("1m2m3m 4m5m6m 7p8p9p 2z2z", listOf(peng("1z"))))
        assertTrue(two.extras.none { it.first.endsWith("一色") })
    }

    @Test fun duiDuiHu() {
        val s = assertNotNull(score("1m1m1m 2p2p2p 3s3s3s 4m4m4m 5p5p"))
        assertEquals(listOf("大门清" to 10, "对对胡" to 5), s.extras)
        assertEquals(20, s.total)
        // 有顺子不是对对胡
        val no = assertNotNull(score("1m2m3m 2p2p2p 3s3s3s 4m4m4m 5p5p"))
        assertTrue(no.extras.none { it.first == "对对胡" })
    }

    @Test fun sevenPairs() {
        val s = assertNotNull(score("1m1m 3m3m 5p5p 7p7p 2s2s 9s9s 1z1z", flowers = 2))
        assertEquals(4, s.hard)           // 硬花翻倍
        assertEquals(listOf("七对" to 15), s.extras)
        assertEquals(5 + 4 + 15, s.total)
        assertTrue(s.menQing)             // 七对门清性质：不受起胡限制，但不加门清花
        assertTrue(s.sevenPairs)
        assertNull(score("1m1m 3m3m 5p5p 7p7p 2s2s 9s9s 1z1z", r = noSeven))
        // 七对 + 清一色
        val qing = assertNotNull(score("1m1m 2m2m 3m3m 4m4m 5m5m 6m6m 9m9m"))
        assertEquals(listOf("清一色" to 10, "七对" to 15), qing.extras)
        assertEquals(30, qing.total)
        // 同一手牌既是普通型又是七对：取总花更高的
        val both = assertNotNull(score("1m1m 2m2m 3m3m 4m4m 5m5m 6m6m 7m7m"))
        assertEquals(true, both.sevenPairs)
    }

    @Test fun gangKai() {
        val kai = assertNotNull(score("1m2m3m 4m5m6m 7s8s9s 2z2z", listOf(ming("5p")), kai = true))
        assertEquals(listOf("杠开" to 5), kai.extras)
        assertEquals(5 + 1 + 5, kai.total)
        // 放冲不算杠开
        val ron = assertNotNull(score("1m2m3m 4m5m6m 7s8s9s 2z2z", listOf(ming("5p")), self = false, kai = true))
        assertTrue(ron.extras.isEmpty())
    }

    @Test fun daDiaoChe() {
        val melds = listOf(peng("1m"), peng("2s"), peng("3p"), peng("4m"))
        val s = assertNotNull(score("5p5p", melds, flowers = 1))
        assertTrue(s.daDiaoChe)
        assertEquals(listOf("对对胡" to 5), s.extras)
        assertEquals((5 + 1 + 5) * 2, s.total)
        assertEquals(11, s.subtotal)
        // 不是四组副露就没有大吊车
        assertFalse(assertNotNull(score("1m2m3m 4m5m6m 7s8s9s 2z2z", listOf(peng("1p")))).daDiaoChe)
    }

    @Test fun softFlowers() {
        val windMelds = listOf(peng("1z"), ming("2z"), bu("3z"), an("4z"))
        val s = assertNotNull(score("9s9s", windMelds))
        assertEquals(1 + 3 + 3 + 4, s.soft)
        val mixed = assertNotNull(score("9s9s", listOf(peng("1z"), ming("5m"), an("7p"), bu("2z"))))
        assertEquals(1 + 1 + 2 + 3, mixed.soft)
        // 非风牌的碰、刻子不算软花；暗刻只算风牌
        val plain = assertNotNull(score("1m1m1m 2p2p2p 3s3s3s 5p5p", listOf(peng("5m"))))
        assertEquals(0, plain.soft)
        val windHand = assertNotNull(score("1z1z1z 2z2z2z 3z3z3z 5p5p", listOf(peng("5m"))))
        assertEquals(6, windHand.soft)
    }

    @Test fun thresholdFlowersExcludeBaseAndPatterns() {
        // 清一色 10 + 底花 5 不计入起胡花数
        val s = assertNotNull(score("1m2m3m 4m5m6m 7m8m9m 5m5m", listOf(peng("9m")), flowers = 1))
        assertEquals(1, s.qualifying)
        assertEquals(16, s.subtotal)
        assertFalse(s.menQing)
    }
}
