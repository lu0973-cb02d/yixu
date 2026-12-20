package com.kc.board.shared.games.gomoku

import kotlin.random.Random
import kotlin.test.*
import kotlin.time.TimeSource

class GomokuComputerTest {
    /** Alternates black and white stones given as (row, column). */
    private fun game(vararg stones: Pair<Int, Int>) = GomokuGame().also { g ->
        for ((r, c) in stones) assertIs<GomokuMoveResult.Accepted>(g.place(GomokuPoint(r, c)))
    }
    private fun move(game: GomokuGame, level: Int, seed: Int) =
        assertNotNull(GomokuAi(game.turn, difficulty = level, random = Random(seed)).chooseMove(game))

    @Test fun everyLevelFinishesOrStopsAFive() {
        val win = game(7 to 3, 8 to 3, 7 to 4, 8 to 4, 7 to 5, 8 to 5, 7 to 6, 8 to 6)
        val block = game(7 to 3, 2 to 2, 7 to 4, 12 to 12, 7 to 5, 7 to 2, 7 to 6)
        for (level in 0..2) for (seed in 1..10) {
            assertTrue(move(win, level, seed) in setOf(GomokuPoint(7, 2), GomokuPoint(7, 7)))
            assertEquals(GomokuPoint(7, 7), move(block, level, seed))
        }
    }

    @Test fun searchingLevelsAnswerAnOpenThree() {
        val three = game(7 to 6, 2 to 2, 7 to 7, 12 to 12, 7 to 8)
        for (level in 1..2) for (seed in 1..10)
            assertTrue(move(three, level, seed) in setOf(4, 5, 9, 10).map { GomokuPoint(7, it) }, "level $level seed $seed")
    }

    @Test fun searchingLevelsWinByAFourAndAThree() {
        // Black's row is closed on one side, the column is open: (7,7) makes a four and an open three at once.
        val g = game(7 to 4, 7 to 3, 7 to 5, 1 to 1, 7 to 6, 1 to 13, 5 to 7, 13 to 1, 6 to 7, 13 to 13)
        for (level in 1..2) for (seed in 1..5) {
            val play = g.copy()
            var plies = 0
            while (!play.isFinished && plies++ < 13) play.place(move(play, if (play.turn == GomokuStone.BLACK) level else 2, seed))
            assertEquals(GomokuStone.BLACK, play.winner, "level $level seed $seed")
        }
    }

    @Test fun sameRandomSameMoveAndTheGameIsLeftAlone() {
        val g = game(7 to 7, 7 to 8, 8 to 8, 6 to 6)
        for (level in 0..2) {
            assertEquals(move(g, level, 5), move(g, level, 5))
            assertEquals(4, g.moveCount)
            assertNull(GomokuAi(GomokuStone.WHITE, difficulty = level).chooseMove(g))
        }
    }

    @Test fun answersToTheSameOpeningDiffer() {
        val g = game(7 to 7)
        for (level in 0..2) assertTrue((1..30).map { move(g, level, it) }.toSet().size >= 3, "level $level")
    }

    @Test fun playsToTheEndOnASmallBoard() {
        for (level in 0..1) {
            val g = GomokuGame(size = 7)
            val random = Random(level)
            while (!g.isFinished) assertIs<GomokuMoveResult.Accepted>(g.place(GomokuAi(g.turn, difficulty = level, random = random).chooseMove(g)!!))
            assertTrue(g.winner != null || g.moveCount == 49)
        }
    }

    @Test fun hardLevelStaysQuickEnoughForTheWebPage() {
        val times = ArrayList<Long>()
        for (seed in 1..2) {
            val g = GomokuGame()
            val ai = Random(seed)
            while (!g.isFinished && g.moveCount < 24) {
                val t0 = TimeSource.Monotonic.markNow()
                val p = GomokuAi(g.turn, difficulty = 2, random = ai).chooseMove(g)!!
                times += t0.elapsedNow().inWholeMilliseconds
                g.place(p)
            }
        }
        println("GOMOKU_HARD_DECISION_MS average=${times.average()} worst=${times.max()}")
        assertTrue(times.max() < 15_000)
    }
}
