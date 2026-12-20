package com.kc.board.shared.games.gomoku

import kotlin.random.Random
import kotlin.test.*
import kotlin.time.TimeSource

class GomokuStrengthTest {
    private fun interface Mover { fun move(game: GomokuGame): GomokuPoint }

    private fun new(level: Int, random: Random) = Mover { GomokuAi(it.turn, difficulty = level, random = random).chooseMove(it)!! }
    private fun old(level: Int, random: Random) = Mover { OldGomokuAi(it.turn, difficulty = level, random = random).chooseMove(it)!! }

    /** The winner, or null for a full board. The first stones are random, so no two games are alike. */
    private fun play(black: Mover, white: Mover, seed: Int): GomokuStone? {
        val game = GomokuGame()
        val random = Random(seed)
        repeat(3) { while (game.place(GomokuPoint(5 + random.nextInt(5), 5 + random.nextInt(5))) !is GomokuMoveResult.Accepted) Unit }
        while (!game.isFinished) assertIs<GomokuMoveResult.Accepted>(game.place((if (game.turn == GomokuStone.BLACK) black else white).move(game)))
        return game.winner
    }

    private fun match(name: String, games: Int, a: (Random) -> Mover, b: (Random) -> Mover): Pair<Int, Int> {
        val results = (0 until games).toList().parallelStream().map { n ->
            val first = n % 2 == 0
            val won = play(if (first) a(Random(n)) else b(Random(n)), if (first) b(Random(-n)) else a(Random(-n)), n / 2)
            if (won == null) 0 else if ((won == GomokuStone.BLACK) == first) 1 else -1
        }.toList()
        println("GOMOKU_MATCH $name: +${results.count { it > 0 }} =${results.count { it == 0 }} -${results.count { it < 0 }}")
        return results.count { it > 0 } to results.count { it < 0 }
    }

    @Test fun newLevelsBeatTheOldOnesAndEachOther() {
        match("new2-old2", 30, { new(2, it) }, { old(2, it) }).let { (w, l) -> assertTrue(w >= 25 && l <= 4, "$w:$l") }
        match("new1-old2", 60, { new(1, it) }, { old(2, it) }).let { (w, l) -> assertTrue(w > l * 2, "$w:$l") }
        match("new2-new1", 40, { new(2, it) }, { new(1, it) }).let { (w, l) -> assertTrue(w > l * 2, "$w:$l") }
        match("new1-new0", 60, { new(1, it) }, { new(0, it) }).let { (w, l) -> assertTrue(w >= 50 && l <= 5, "$w:$l") }
        match("new0-old0", 60, { new(0, it) }, { old(0, it) })
    }

    /** Beats the computer once with the strongest level playing black, then plays the same stones again. */
    private fun repeats(computer: (Random) -> Mover, seed: Int): Int? {
        val line = ArrayList<GomokuPoint>()
        val game = GomokuGame()
        val black = new(2, Random(seed))
        val white = computer(Random(seed))
        while (!game.isFinished) {
            val p = (if (game.turn == GomokuStone.BLACK) black else white).move(game)
            if (game.turn == GomokuStone.BLACK) line += p
            game.place(p)
        }
        if (game.winner != GomokuStone.BLACK) return null
        return (1..40).count { n ->
            val again = GomokuGame()
            val reply = computer(Random(1000 * seed + n))
            for (p in line) {
                if (again.place(p) !is GomokuMoveResult.Accepted || again.isFinished) break
                again.place(reply.move(again))
                if (again.isFinished) break
            }
            again.winner == GomokuStone.BLACK
        }
    }

    @Test fun aWonLineDoesNotWinAgain() {
        val before = (1..4).mapNotNull { repeats({ r -> old(2, r) }, it) }
        println("GOMOKU_REPLAY old level 2: $before of 40")
        assertTrue(before.isNotEmpty() && before.all { it == 40 })
        for (level in 0..2) {
            val now = (1..if (level == 2) 4 else 8).toList().parallelStream().map { repeats({ r -> new(level, r) }, it) }.toList().filterNotNull()
            println("GOMOKU_REPLAY new level $level: $now of 40")
            // Against a far stronger player a short line can come round again: the first replies are few. Never reliably, though.
            assertTrue(now.all { it <= 8 } && now.sum() <= now.size * 4, "level $level: $now")
        }
    }

    @Test fun recordsTimePerMove() {
        for (level in 0..2) {
            val times = ArrayList<Double>()
            for (seed in 1..3) {
                val game = GomokuGame()
                val mover = new(level, Random(seed))
                while (!game.isFinished && game.moveCount < 60) {
                    val t0 = TimeSource.Monotonic.markNow()
                    val p = mover.move(game)
                    times += t0.elapsedNow().inWholeMicroseconds / 1000.0
                    game.place(p)
                }
            }
            println("GOMOKU_TIME level=$level moves=${times.size} avgMs=${times.average()} maxMs=${times.max()}")
            assertTrue(times.average() < 400 && times.max() < 4_000)
        }
    }
}
