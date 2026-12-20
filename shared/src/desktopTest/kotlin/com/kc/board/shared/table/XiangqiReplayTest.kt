package com.kc.board.shared.table

import com.kc.board.shared.games.chess.*
import kotlin.random.Random
import kotlin.test.*

/** A line that beat the computer once must not beat it every time it is played again. */
class XiangqiReplayTest {
    private val rules = ChineseChessEngine()

    /** Plays red far deeper than the computer, like a person who has worked out a win. */
    private fun expert(game: ChineseChessGame, random: Random, opening: Boolean): TableAction.Move? {
        val state = game.state
        val legal = rules.legalMoves(state).filter { move ->
            game.play(move)
            val fine = game.repetition?.let { it.lossSide != state.sideToMove && it.warnedSide != state.sideToMove } ?: true
            val drawn = game.status() == ChessGameStatus.DRAW
            game.undo()
            fine && !drawn
        }
        if (legal.isEmpty()) return null
        val searcher = XqSearcher(state, XqConfig(24, 1_500_000, if (opening) 20 else 0, 20, true), game.repeatable().dropLast(1), random)
        val roots = IntArray(legal.size) { searcher.encodeRoot(legal[it].from.index(), legal[it].to.index()) }
        val m = searcher.searchRoot(roots, IntArray(roots.size))
        val from = m and 127; val to = (m shr 7) and 127
        return TableAction.Move(from % 9, from / 9, to % 9, to / 9)
    }

    private fun ChineseChessGame.play(m: TableAction.Move) = play(ChessPosition(m.fromX, m.fromY), ChessPosition(m.toX, m.toY))

    private fun winningLine(level: Int, seed: Int): List<TableAction.Move>? {
        val game = ChineseChessGame()
        val random = Random(seed)
        val line = ArrayList<TableAction.Move>()
        while (game.status() == ChessGameStatus.ONGOING && line.size < 70) {
            val mine = expert(game, random, line.size < 4) ?: return null
            assertTrue(game.play(mine)); line += mine
            if (game.status() != ChessGameStatus.ONGOING) break
            assertTrue(game.play(assertNotNull(XiangqiComputer(level).choose(game.state, game.copy()))))
        }
        return line.takeIf { game.status() == ChessGameStatus.RED_WON }
    }

    private fun repeats(level: Int, line: List<TableAction.Move>): Boolean {
        val game = ChineseChessGame()
        for (m in line) {
            if (!game.play(m)) return false
            if (game.status() != ChessGameStatus.ONGOING) break
            game.play(assertNotNull(XiangqiComputer(level).choose(game.state, game.copy())))
        }
        return game.status() == ChessGameStatus.RED_WON
    }

    @Test fun aWonLineDoesNotWinAgain() {
        val lines = (0..2).flatMap { level -> (1..4).map { level to it } }.parallelStream()
            .map { (level, seed) -> level to winningLine(level, seed) }.toList()
        for ((level, line) in lines) {
            if (line == null) { println("XIANGQI_REPLAY level=$level no win"); continue }
            val again = (1..40).toList().parallelStream().filter { repeats(level, line) }.count()
            println("XIANGQI_REPLAY level=$level moves=${line.size} repeated=$again of 40")
            assertTrue(again <= 2, "level $level loses to the same ${line.size} moves $again times of 40")
        }
        assertTrue(lines.any { it.second != null }, "the expert never won, so nothing was checked")
    }
}
