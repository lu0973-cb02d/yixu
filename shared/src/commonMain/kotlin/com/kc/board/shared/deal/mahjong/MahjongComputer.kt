package com.kc.board.shared.deal.mahjong

import kotlin.random.Random

/**
 * 电脑牌手：只看 [MahjongView]，返回值一定取自 view.actions。
 * 0 级：随机打孤张；1 级：能胡就胡、杠、保留搭子对子、能听牌就听最宽的牌，按情况碰；
 * 2 级：再避免危险牌（别人没打过且场上出现少的牌、别人在做的花色/风），并倾向门清与清一色。
 */
object MahjongComputer {
    fun decide(view: MahjongView, level: Int, random: Random): MahjongMove? {
        val actions = view.actions
        if (actions.isEmpty()) return null
        val lv = level.coerceIn(0, 2)
        val move = when (view.phase) {
            MahjongPhase.SETTLED -> MahjongMove.Next
            MahjongPhase.CLAIM -> claim(view, lv, random)
            MahjongPhase.TURN -> turn(view, lv, random)
        }
        return if (move in actions) move else actions.firstOrNull { it is MahjongMove.Pass } ?: actions.first()
    }

    // ---------------------------------------------------------------- claims

    private fun claim(view: MahjongView, level: Int, random: Random): MahjongMove {
        val actions = view.actions
        if (MahjongMove.Win in actions) return MahjongMove.Win
        val tile = view.lastDiscard
        val me = view.seats.getOrNull(view.viewer)
        val hasOpen = me?.melds?.isNotEmpty() == true
        actions.filterIsInstance<MahjongMove.Gang>().firstOrNull()?.let { g ->
            if (level >= 1 && (tile?.isWind == true || hasOpen || random.nextInt(2) == 0)) return g
        }
        if (MahjongMove.Peng in actions) {
            val counts = counts(view.myHand)
            val pairs = counts.count { it == 2 }
            val take = when (level) {
                0 -> random.nextInt(4) == 0
                1 -> tile?.isWind == true || hasOpen || pairs >= 3
                else -> tile?.isWind == true || hasOpen
            }
            if (take) return MahjongMove.Peng
        }
        return MahjongMove.Pass
    }

    // ---------------------------------------------------------------- turn

    private fun turn(view: MahjongView, level: Int, random: Random): MahjongMove {
        val actions = view.actions
        if (MahjongMove.Win in actions) return MahjongMove.Win
        if (level >= 1) actions.filterIsInstance<MahjongMove.Gang>().firstOrNull()?.let { return it }
        val candidates = actions.filterIsInstance<MahjongMove.Discard>().map { it.tile }
        val tiles = (view.myHand + listOfNotNull(view.drawn)).sorted()
        val tile = if (level == 0) pickRandomIsolated(tiles, candidates, random) else pickSmart(view, level, tiles, candidates, random)
        return MahjongMove.Discard(tile)
    }

    private fun counts(tiles: List<Tile>): IntArray {
        val c = IntArray(MahjongHands.KINDS)
        for (t in tiles) { val i = MahjongHands.index(t); if (i >= 0) c[i]++ }
        return c
    }

    private fun neighbours(c: IntArray, i: Int, d: Int): Int {
        if (i >= 27) return 0
        val r = i % 9
        var n = 0
        if (r - d >= 0) n += c[i - d]
        if (r + d <= 8) n += c[i + d]
        return n
    }

    private fun pickRandomIsolated(tiles: List<Tile>, candidates: List<Tile>, random: Random): Tile {
        val c = counts(tiles)
        val isolated = candidates.filter {
            val i = MahjongHands.index(it)
            c[i] == 1 && neighbours(c, i, 1) == 0 && neighbours(c, i, 2) == 0
        }
        return (isolated.ifEmpty { candidates }).let { it[random.nextInt(it.size)] }
    }

    private fun keepValue(c: IntArray, i: Int, level: Int, dominant: Int): Double {
        var v = when (c[i]) { 0, 1 -> 0.0; 2 -> 5.0; else -> 9.0 }
        if (i >= 27) {
            if (c[i] == 1) v = 0.3 else v += 1.5
        } else {
            v += 3.0 * neighbours(c, i, 1) + 1.5 * neighbours(c, i, 2)
            val r = i % 9
            v += if (r == 0 || r == 8) -0.5 else if (r in 3..5) 0.5 else 0.0
            if (level >= 2 && dominant >= 0 && i / 9 != dominant) v -= 2.0
        }
        if (level >= 2 && i >= 27 && c[i] == 1 && dominant >= 0) v -= 0.5
        return v
    }

    private fun visibleCounts(view: MahjongView, tiles: List<Tile>): IntArray {
        val v = counts(tiles)
        for (s in view.seats) {
            for (t in s.discards) { val i = MahjongHands.index(t); if (i >= 0) v[i]++ }
            for (m in s.melds) for (t in m.tiles) {
                val i = MahjongHands.index(t)
                if (i >= 0) v[i] += if (m.type == MeldType.AN_GANG && m.tiles.size == 1) 4 else 1
            }
        }
        return v
    }

    private fun pickSmart(view: MahjongView, level: Int, tiles: List<Tile>, candidates: List<Tile>, random: Random): Tile {
        val c = counts(tiles)
        val visible = visibleCounts(view, tiles)
        val me = view.seats.getOrNull(view.viewer)
        val myMelds = me?.melds ?: emptyList()
        // the number suit this hand leans towards (for 清一色/混一色), only when clearly ahead
        val bySuit = IntArray(3) { s -> (0 until 9).sumOf { c[s * 9 + it] } }
        val domIdx = bySuit.indices.maxByOrNull { bySuit[it] } ?: -1
        val dominant = if (domIdx >= 0 && bySuit[domIdx] >= 7) domIdx else -1

        // 1. a discard that leaves the hand waiting: take the widest wait (by tiles still unseen)
        var bestWait = 0
        val tenpai = mutableListOf<Tile>()
        for (d in candidates) {
            val rest = tiles.toMutableList().also { it.remove(d) }
            if (rest.size + 3 * myMelds.size != 13) continue
            val w = MahjongHands.waits(rest, myMelds, view.rules)
            if (w.isEmpty()) continue
            val n = w.sumOf { maxOf(0, 4 - visible[MahjongHands.index(it)]) }
            if (n > bestWait) { bestWait = n; tenpai.clear(); tenpai += d } else if (n == bestWait && n > 0) tenpai += d
        }
        val pool = if (bestWait > 0) tenpai else candidates

        // 2. keep pairs, runs and triplets; discard the loosest tile
        val oppMelds = view.seats.filter { it.seat != view.viewer }
        val scored = pool.map { t ->
            val i = MahjongHands.index(t)
            var score = keepValue(c, i, level, dominant)
            if (level >= 2) {
                val seenOutByOthers = oppMelds.any { o -> t in o.discards }
                if (!seenOutByOthers) score += maxOf(0, 4 - visible[i]) * 0.5
                for (o in oppMelds) {
                    if (t.isNumber && o.melds.count { m -> m.tiles.first().suit == t.suit } >= 2) score += 2.0
                    if (t.isWind && o.melds.any { m -> m.tiles.first().isWind }) score += 1.0
                }
            }
            t to score
        }
        val low = scored.minOf { it.second }
        val best = scored.filter { it.second <= low + 1e-9 }.map { it.first }
        return best[random.nextInt(best.size)]
    }
}
