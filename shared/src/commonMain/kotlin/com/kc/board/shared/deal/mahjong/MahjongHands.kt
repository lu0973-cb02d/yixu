package com.kc.board.shared.deal.mahjong

/**
 * 一手牌的计分结果。花数口径：总花 = (底花 5 + 硬花 + 软花 + 牌型加花) ×（大吊车 2）。
 * 起胡门槛只看 [qualifying]（硬花 + 软花），门清（[menQing]）不受限制。
 */
data class MahjongScore(
    val hard: Int,
    val soft: Int,
    /** 牌型加花，按显示顺序，如 "清一色" to 10。 */
    val extras: List<Pair<String, Int>>,
    val daDiaoChe: Boolean,
    /** 大门清、小门清（以及七对）：不受起胡限制。 */
    val menQing: Boolean,
    val sevenPairs: Boolean,
) {
    val base: Int get() = BASE_FLOWERS
    val subtotal: Int get() = base + hard + soft + extras.sumOf { it.second }
    val total: Int get() = subtotal * (if (daDiaoChe) 2 else 1)

    /** 用于起胡比较的花数（不含底花和牌型加花）。 */
    val qualifying: Int get() = hard + soft

    /** Whether this hand may win under [threshold]. */
    fun reaches(threshold: WinThreshold, selfDrawn: Boolean): Boolean =
        menQing || qualifying >= if (selfDrawn) threshold.selfDrawn else threshold.discard

    companion object { const val BASE_FLOWERS = 5 }
}

/** 苏州麻将判胡、听牌与花数计算。牌下标：万 0..8、条 9..17、筒 18..26、风 27..30。 */
object MahjongHands {
    const val KINDS = 31

    fun index(tile: Tile): Int = when (tile.suit) {
        TileSuit.WAN -> tile.rank - 1
        TileSuit.TIAO -> 9 + tile.rank - 1
        TileSuit.TONG -> 18 + tile.rank - 1
        TileSuit.WIND -> 27 + tile.rank - 1
        else -> -1
    }

    fun tile(index: Int): Tile = when {
        index < 9 -> Tile(TileSuit.WAN, index + 1)
        index < 18 -> Tile(TileSuit.TIAO, index - 8)
        index < 27 -> Tile(TileSuit.TONG, index - 17)
        else -> Tile(TileSuit.WIND, index - 26)
    }

    /** 张数表；含花牌时返回 null。 */
    fun counts(tiles: List<Tile>): IntArray? {
        val c = IntArray(KINDS)
        for (t in tiles) {
            val i = index(t)
            if (i < 0) return null
            c[i]++
        }
        return c
    }

    private fun setsOnly(c: IntArray, from: Int): Boolean {
        var i = from
        while (i < KINDS && c[i] == 0) i++
        if (i == KINDS) return true
        if (c[i] >= 3) {
            c[i] -= 3
            val ok = setsOnly(c, i)
            c[i] += 3
            if (ok) return true
        }
        if (i < 27 && i % 9 <= 6 && c[i + 1] > 0 && c[i + 2] > 0) {
            c[i]--; c[i + 1]--; c[i + 2]--
            val ok = setsOnly(c, i)
            c[i]++; c[i + 1]++; c[i + 2]++
            if (ok) return true
        }
        return false
    }

    /** 一对将 + 若干刻子/顺子。 */
    fun isStandard(c: IntArray): Boolean {
        if (c.sum() % 3 != 2) return false
        for (p in 0 until KINDS) {
            if (c[p] >= 2) {
                c[p] -= 2
                val ok = setsOnly(c, 0)
                c[p] += 2
                if (ok) return true
            }
        }
        return false
    }

    /** 七对：14 张全部成对（四张相同算两对）。 */
    fun isSevenPairs(c: IntArray): Boolean = c.sum() == 14 && c.all { it % 2 == 0 }

    private fun winning(c: IntArray, noMelds: Boolean, rules: MahjongRules): Boolean =
        isStandard(c) || (rules.sevenPairs && noMelds && isSevenPairs(c))

    /** [concealed] 为含和牌在内的暗牌（14 − 3×副露数 张）；花牌不可能在内。 */
    /** 软花 of one exposed set. */
    private fun softOf(m: Meld): Int {
        val wind = m.tiles.first().isWind
        return when (m.type) {
            MeldType.PENG -> if (wind) 1 else 0
            MeldType.MING_GANG, MeldType.BU_GANG -> if (wind) 3 else 1
            MeldType.AN_GANG -> if (wind) 4 else 2
        }
    }

    /** 硬花 + 软花 a hand holds as it stands, the figure a win is measured by: what is on the table and 风暗刻 in hand. */
    fun flowersHeld(concealed: List<Tile>, melds: List<Meld>, flowerCount: Int): Int =
        flowerCount + melds.sumOf { softOf(it) } + 2 * concealed.filter { it.isWind }.groupBy { it }.count { it.value.size >= 3 }

    fun isWinning(concealed: List<Tile>, melds: List<Meld>, rules: MahjongRules): Boolean {
        if (concealed.size + 3 * melds.size != 14) return false
        val c = counts(concealed) ?: return false
        return winning(c, melds.isEmpty(), rules)
    }

    /** 听牌：[concealed] 为 13 − 3×副露数 张时，列出能胡的非花牌（不考虑起胡花数），已见 4 张的不列。 */
    fun waits(concealed: List<Tile>, melds: List<Meld>, rules: MahjongRules): List<Tile> {
        if (concealed.size + 3 * melds.size != 13) return emptyList()
        val c = counts(concealed) ?: return emptyList()
        val meldCount = IntArray(KINDS)
        for (m in melds) for (t in m.tiles) {
            val i = index(t)
            if (i >= 0) meldCount[i] += if (m.type == MeldType.AN_GANG && m.tiles.size == 1) 4 else 1
        }
        val out = mutableListOf<Tile>()
        for (i in 0 until KINDS) {
            if (c[i] + meldCount[i] >= 4) continue
            c[i]++
            if (winning(c, melds.isEmpty(), rules)) out += tile(i)
            c[i]--
        }
        return out
    }

    private fun tripletsOnly(c: IntArray): Boolean {
        var pairs = 0
        for (n in c) when (n) { 0, 3 -> {}; 2 -> pairs++; else -> return false }
        return pairs == 1
    }

    /**
     * 计算和牌的花数；不是和牌时返回 null。[concealed] 含和牌；[flowerCount] 为亮出的花牌数；
     * [gangKai] 表示这次自摸的牌来自补牌（杠后或补花后）；[winTile] 仅用于放冲时判断这张是否算暗刻。
     * 能同时按普通型和七对计时取总花更高者。
     */
    fun score(
        concealed: List<Tile>,
        melds: List<Meld>,
        flowerCount: Int,
        selfDrawn: Boolean = true,
        gangKai: Boolean = false,
        winTile: Tile? = null,
        rules: MahjongRules,
    ): MahjongScore? {
        if (concealed.size + 3 * melds.size != 14) return null
        val c = counts(concealed) ?: return null
        val all = concealed + melds.flatMap { it.tiles }
        val suits = all.filter { it.isNumber }.map { it.suit }.toSet()
        val hasWind = all.any { it.isWind }
        val openMelds = melds.any { it.type != MeldType.AN_GANG }

        fun build(seven: Boolean): MahjongScore {
            val extras = mutableListOf<Pair<String, Int>>()
            var soft = 0
            if (!seven) {
                soft = melds.sumOf { softOf(it) }
                for (i in 27 until KINDS) {
                    if (c[i] == 3) soft += if (!selfDrawn && winTile != null && index(winTile) == i) 1 else 2
                }
                // 大门清 is "no 花 of any kind": plain 碰 keep it, a 风碰, a 风暗刻 or any 杠 counts 花 and loses it.
                when {
                    flowerCount == 0 && soft == 0 -> extras += "大门清" to 10
                    !openMelds -> extras += "小门清" to 5
                }
            }
            val hard = if (seven) flowerCount * 2 else flowerCount
            if (suits.size == 1) extras += if (hasWind) "混一色" to 5 else "清一色" to 10
            if (!seven && tripletsOnly(c)) extras += "对对胡" to 5
            if (seven) extras += "七对" to 15
            if (selfDrawn && gangKai) extras += "杠开" to 5
            return MahjongScore(
                hard = hard, soft = soft, extras = extras,
                daDiaoChe = !seven && concealed.size == 2,
                menQing = seven || !openMelds || (flowerCount == 0 && soft == 0),
                sevenPairs = seven,
            )
        }

        val options = mutableListOf<MahjongScore>()
        if (isStandard(c)) options += build(false)
        if (rules.sevenPairs && melds.isEmpty() && isSevenPairs(c)) options += build(true)
        return options.maxByOrNull { it.total }
    }
}
