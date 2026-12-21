package com.kc.board.shared.table

import com.kc.board.shared.games.chess.*
import kotlin.random.Random
import kotlin.test.*
import kotlin.time.TimeSource

/**
 * The strongest level thinks the longest. The app and the web page give it [LIMIT] ms; the web page thinks in a
 * worker, so the page stays usable meanwhile. Prints the timings (XIANGQI_TIMING) for every platform.
 */
class XiangqiTimingTest {
    @Test fun strongestLevelKeepsToItsTime() {
        var worst = 0L
        var total = 0L
        var moves = 0
        for (seed in 1..3) {
            val game = ChineseChessGame()
            val random = Random(seed)
            // Out of the opening book, where the real thinking starts.
            repeat(12) { game.legalMoves().let { game.play(it[random.nextInt(it.size)]) } }
            repeat(2) {
                if (game.status() != ChessGameStatus.ONGOING) return@repeat
                val start = TimeSource.Monotonic.markNow()
                val move = assertNotNull(XiangqiComputer(2, random, millis = LIMIT).choose(game.state, game.copy()))
                val ms = start.elapsedNow().inWholeMilliseconds
                worst = maxOf(worst, ms); total += ms; moves++
                assertTrue(game.play(ChessPosition(move.fromX, move.fromY), ChessPosition(move.toX, move.toY)))
            }
        }
        println("XIANGQI_TIMING level 2: average ${total / moves} ms, worst $worst ms over $moves moves")
        assertTrue(worst < LIMIT * 2, "a level-2 move took $worst ms")
    }

    private companion object { const val LIMIT = 3500 }
}
