package com.kc.board.shared.games.gomoku

import kotlin.math.abs
import kotlin.random.Random

/** What a stone makes of one line through it, from the four cells on either side (3^8 cases, worked out once). */
internal object GomokuShapes {
    const val ONE = 1
    const val HALF_TWO = 2
    const val TWO = 3
    const val HALF_THREE = 4
    /** Becomes an open four unless it is answered. */
    const val THREE = 5
    /** One cell completes five. */
    const val FOUR = 6
    /** Two cells complete five. */
    const val OPEN_FOUR = 7
    const val FIVE = 8

    /** Index: the eight cells from one end to the other as base-3 digits, 0 empty, 1 own, 2 closed. */
    val table = IntArray(6561) { -1 }
    private val unit = intArrayOf(2187, 729, 243, 81, 27, 9, 3, 1)

    init { for (key in table.indices) shape(key) }

    private fun shape(key: Int): Int {
        if (table[key] >= 0) return table[key]
        fun cell(i: Int) = key / unit[i] % 3
        var run = 1
        var i = 3
        while (i >= 0 && cell(i) == 1) { run++; i-- }
        i = 4
        while (i < 8 && cell(i) == 1) { run++; i++ }
        val result = if (run >= 5) FIVE else {
            var fives = 0
            var best = 0
            for (c in 0 until 8) if (cell(c) == 0) {
                val next = shape(key + unit[c])
                if (next == FIVE) fives++
                best = maxOf(best, next)
            }
            when {
                fives >= 2 -> OPEN_FOUR
                fives == 1 -> FOUR
                best == OPEN_FOUR -> THREE
                best == FOUR -> HALF_THREE
                best == THREE -> TWO
                best == HALF_THREE -> HALF_TWO
                best > 0 -> ONE
                else -> 0
            }
        }
        table[key] = result
        return result
    }
}

/**
 * The gomoku opponent: forced wins by consecutive fours, then iterative deepening alpha-beta that only looks at
 * the answers when the other side threatens. Effort is a fixed number of nodes, never the clock, and only Int
 * arithmetic is used: the web page searches on the browser's main thread.
 *
 * Every search values the cells a little differently, so equal moves change from game to game and a line that
 * beat the computer once does not go on winning when it is simply played again.
 */
internal class GomokuSearch(game: GomokuGame, private val level: Int, private val random: Random) {
    private class Abort : Exception()

    private val size = game.size
    private val stride = size + 2 * PAD
    private val board = IntArray(stride * stride) { CLOSED }
    private val cells = IntArray(size * size) { (it / size + PAD) * stride + it % size + PAD }
    private val lines = intArrayOf(1, stride, stride + 1, stride - 1)
    // For each side (index side * board.size + cell): what a stone there would make, and what that is worth.
    private val kind = IntArray(3 * board.size)
    private val worth = IntArray(3 * board.size)
    private val total = IntArray(3)
    private val bias = IntArray(board.size)
    private val moves = Array(MAX_PLY) { IntArray(CHOICES) }
    private val order = Array(MAX_PLY) { IntArray(CHOICES) }
    private val me = if (game.turn == GomokuStone.BLACK) 1 else 2
    private val stones = game.moveCount
    var nodes = 0
        private set
    private var limit = 0
    var reachedDepth = 0
        private set

    init {
        val middle = size / 2
        for (at in cells) {
            board[at] = 0
            bias[at] = 6 - maxOf(abs(row(at) - middle), abs(column(at) - middle)) + random.nextInt(MOOD)
        }
        for (move in game.moves) board[(move.point.row + PAD) * stride + move.point.column + PAD] = if (move.stone == GomokuStone.BLACK) 1 else 2
        for (at in cells) { refresh(1, at); refresh(2, at) }
        for (at in cells) if (board[at] != 0) total[board[at]] += bias[at]
    }

    private fun row(at: Int) = at / stride - PAD
    private fun column(at: Int) = at % stride - PAD
    private fun point(at: Int) = GomokuPoint(row(at), column(at))

    fun choose(): GomokuPoint? {
        val free = cells.filter { board[it] == 0 }
        if (free.isEmpty()) return null
        if (stones == 0) return GomokuPoint(size / 2, size / 2)
        val them = 3 - me
        free.filter { kind[me * board.size + it] == FIVE }.let { if (it.isNotEmpty()) return point(it.random(random)) }
        free.filter { kind[them * board.size + it] == FIVE }.let { if (it.isNotEmpty()) return point(it.random(random)) }
        if (stones == 1) {
            val near = free.filter { at -> lines.any { board[at + it] == them || board[at - it] == them } && bias[at] >= 4 }
            if (near.isNotEmpty()) return point(near.random(random))
        }
        if (level <= 0) return point(beginner(free))
        limit = FORCED_NODES[level]
        val win = try { fours(me, FORCED_DEPTH[level]) } catch (_: Abort) { -1 }
        if (win > 0) return point(win)
        return point(search(free))
    }

    /** Sees only the move itself, and now and then settles for the second or third best. */
    private fun beginner(free: List<Int>): Int {
        val ranked = free.sortedByDescending { value(me, it) }
        return if (random.nextInt(100) < 35) ranked[random.nextInt(minOf(4, ranked.size))] else ranked[0]
    }

    // ---- the board ----

    private fun refresh(side: Int, at: Int) {
        val i = side * board.size + at
        val before = worth[i]
        if (board[at] != 0) { kind[i] = 0; worth[i] = 0; total[side] -= before; return }
        var fours = 0
        var threes = 0
        var best = 0
        var sum = 0
        for (d in lines) {
            var key = 0
            for (n in -4..4) if (n != 0) {
                val stone = board[at + n * d]
                key = key * 3 + if (stone == 0) 0 else if (stone == side) 1 else 2
            }
            val shape = GomokuShapes.table[key]
            if (shape == GomokuShapes.FOUR) fours++ else if (shape == GomokuShapes.THREE) threes++
            if (shape > best) best = shape
            sum += WORTH[shape]
        }
        kind[i] = when {
            best == GomokuShapes.FIVE -> FIVE
            best == GomokuShapes.OPEN_FOUR || fours >= 2 -> DOUBLE_FOUR
            fours == 1 -> FOUR
            threes >= 1 -> THREE
            else -> 0
        }
        if (fours == 1 && threes >= 1) sum += FOUR_THREE else if (threes >= 2) sum += TWO_THREES
        worth[i] = sum
        total[side] += sum - before
    }

    private fun around(at: Int) {
        refresh(1, at); refresh(2, at)
        for (d in lines) for (way in -1..1 step 2) {
            var p = at
            for (n in 1..4) {
                p += d * way
                if (board[p] == CLOSED) break
                if (board[p] == 0) { refresh(1, p); refresh(2, p) }
            }
        }
    }

    private fun put(side: Int, at: Int) { board[at] = side; total[side] += bias[at]; around(at) }
    private fun lift(side: Int, at: Int) { board[at] = 0; total[side] -= bias[at]; around(at) }

    private fun value(side: Int, at: Int): Int = worth[side * board.size + at] * 10 + worth[(3 - side) * board.size + at] * 9 + bias[at]

    private fun find(side: Int, what: Int): Int {
        val off = side * board.size
        for (at in cells) if (kind[off + at] == what) return at
        return 0
    }

    // ---- wins by fours alone: each must be answered in one place ----

    /** The first move of a win by consecutive fours for [side] to move, or 0. */
    private fun fours(side: Int, depth: Int): Int {
        if (++nodes > limit) throw Abort()
        val off = side * board.size
        val other = (3 - side) * board.size
        var must = 0
        var double = 0
        var any = false
        for (at in cells) {
            when (kind[off + at]) { FIVE -> return at; DOUBLE_FOUR -> double = at; FOUR -> any = true }
            if (kind[other + at] == FIVE) { if (must != 0) return 0; must = at }
        }
        if (must != 0) {
            if (kind[off + must] == DOUBLE_FOUR) return must
            return if (kind[off + must] == FOUR && depth > 0 && fourWins(side, must, depth)) must else 0
        }
        if (double != 0) return double
        if (!any || depth <= 0) return 0
        for (at in cells) if (kind[off + at] == FOUR && fourWins(side, at, depth)) return at
        return 0
    }

    private fun fourWins(side: Int, at: Int, depth: Int): Boolean {
        put(side, at)
        val answer = find(side, FIVE)
        put(3 - side, answer)
        val wins = try { fours(side, depth - 1) != 0 } finally { lift(3 - side, answer); lift(side, at) }
        return wins
    }

    // ---- alpha-beta ----

    private fun search(free: List<Int>): Int {
        val them = 3 - me
        var ranked = choices(me, 0).let { n -> moves[0].copyOf(n).toList() }.ifEmpty { listOf(free.maxBy { bias[it] }) }
        if (ranked.size == 1) return ranked[0]
        // A move that lets the other side win by fours is no move, however good it looks.
        limit = nodes + FORCED_NODES[level] * 4
        fun safe(at: Int): Boolean {
            put(me, at)
            return try { fours(them, FORCED_DEPTH[level]) == 0 } catch (_: Abort) { true } finally { lift(me, at) }
        }
        var sound = ranked.filter(::safe)
        if (sound.isEmpty()) sound = free.filter { value(me, it) > bias[it] && it !in ranked }.sortedByDescending { value(me, it) }.take(40).filter(::safe)
        if (sound.isNotEmpty()) ranked = sound
        if (ranked.size == 1) return ranked[0]
        limit = nodes + NODES[level]
        var best = ranked[0]
        for (depth in 2..MAX_DEPTH[level]) {
            val scores = HashMap<Int, Int>()
            var alpha = -INF
            var top = ranked[0]
            try {
                for (at in ranked) {
                    put(me, at)
                    val v = try { -negamax(them, depth - 1, -INF, -alpha, 1) } finally { lift(me, at) }
                    scores[at] = if (v > alpha) v else -INF
                    if (v > alpha) { alpha = v; top = at }
                }
            } catch (_: Abort) {
                // The last best move is looked at first, so anything that beat it here is better.
                return if (alpha > -INF) top else best
            }
            best = top
            reachedDepth = depth
            if (alpha > SURE || alpha < -SURE) break
            ranked = ranked.sortedByDescending { scores.getValue(it) }
        }
        return best
    }

    private fun negamax(side: Int, depth: Int, alphaIn: Int, beta: Int, ply: Int): Int {
        if (++nodes > limit) throw Abort()
        val off = side * board.size
        val other = (3 - side) * board.size
        var must = 0
        var double = false
        var any = false
        for (at in cells) {
            when (kind[off + at]) { FIVE -> return WIN - ply; DOUBLE_FOUR -> double = true; FOUR -> any = true }
            if (kind[other + at] == FIVE) { if (must != 0) return ply + 1 - WIN; must = at }
        }
        if (must != 0) {
            if (ply >= MAX_PLY - 1) return standing(side)
            put(side, must)
            return try { -negamax(3 - side, depth, -beta, -alphaIn, ply + 1) } finally { lift(side, must) }
        }
        if (double) return WIN - ply - 2
        if (depth <= 0 || ply >= MAX_PLY - 1) return if (any && fours(side, LEAF_DEPTH[level]) != 0) WIN - ply - 4 else standing(side)
        val n = choices(side, ply)
        if (n == 0) return standing(side)
        var alpha = alphaIn
        var best = -INF
        for (i in 0 until n) {
            val at = moves[ply][i]
            put(side, at)
            val v = try { -negamax(3 - side, depth - 1, -beta, -alpha, ply + 1) } finally { lift(side, at) }
            if (v > best) best = v
            if (v > alpha) alpha = v
            if (alpha >= beta) break
        }
        return best
    }

    private fun standing(side: Int): Int = total[side] * 5 / 4 - total[3 - side]

    /** Fills [moves] for [ply], best first: the answers to an open three if there is one, else the likeliest cells. */
    private fun choices(side: Int, ply: Int): Int {
        val off = side * board.size
        val other = (3 - side) * board.size
        val threatened = find(3 - side, DOUBLE_FOUR) != 0
        val out = moves[ply]
        val score = order[ply]
        val most = if (threatened) CHOICES else WIDTH[level]
        var n = 0
        for (at in cells) {
            if (board[at] != 0 || worth[off + at] + worth[other + at] == 0) continue
            if (threatened && kind[other + at] < FOUR && kind[off + at] < FOUR) continue
            val v = value(side, at)
            if (n == most && v <= score[n - 1]) continue
            var i = if (n < most) n++ else n - 1
            while (i > 0 && score[i - 1] < v) { score[i] = score[i - 1]; out[i] = out[i - 1]; i-- }
            score[i] = v; out[i] = at
        }
        return n
    }

    private companion object {
        const val PAD = 4
        const val CLOSED = 3
        // What a stone on a cell threatens.
        const val THREE = 1
        const val FOUR = 2
        const val DOUBLE_FOUR = 3
        const val FIVE = 4
        val WORTH = intArrayOf(0, 1, 4, 14, 18, 60, 70, 400, 4000)
        const val FOUR_THREE = 250
        const val TWO_THREES = 130
        const val WIN = 1_000_000
        const val SURE = 900_000
        const val INF = 10_000_000
        const val MAX_PLY = 40
        const val CHOICES = 24
        /** Spread of the random value of a cell: less than a half-open two. */
        const val MOOD = 4
        // By level; the beginner searches nothing.
        val NODES = intArrayOf(0, 2500, 22000)
        val FORCED_NODES = intArrayOf(0, 300, 2500)
        val FORCED_DEPTH = intArrayOf(0, 4, 12)
        val LEAF_DEPTH = intArrayOf(0, 1, 4)
        val MAX_DEPTH = intArrayOf(0, 4, 12)
        val WIDTH = intArrayOf(0, 8, 12)
    }
}
