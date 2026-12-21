package com.kc.board.shared.table
import com.kc.board.shared.games.chess.*
import kotlin.random.Random
import kotlin.test.*

/** Attack plans a person repeats: from,to squares as file a-i and rank 0-9 counted from red. Played whenever they are legal and not a plain gift. */
private val formulas = linkedMapOf(
    "double cannon" to "h2e2 h0g2 e2e6 b2e2 i0h0 h0h6 h6e6 b0c2 a0b0",
    "cannon and rook" to "h2e2 h0g2 i0h0 h0h6 h6g6 b2b6 b0c2 a0b0 c3c4",
    "cross rook" to "h2e2 h0g2 i0i1 i1d1 d1d7 b0c2 b2b6 a0a1 a1f1",
    "river cannon" to "b2b6 h2e2 h0g2 i0h0 b6e6 h0h6 b0c2 a0b0 b0b6",
    "central pawn" to "h2e2 h0g2 i0h0 b0c2 e3e4 e4e5 e5e6 c2e3 e3f5",
    "two horses" to "h2e2 h0g2 g3g4 g2h4 h4g6 b0c2 c3c4 c2d4 i0i1 i1f1",
    "bottom cannon" to "h2e2 h0g2 i0h0 b2c2 c3c4 c4c5 c5c6 c2c9 b0c2 a0b0",
    "left cannon" to "b2e2 b0c2 a0b0 h2h6 b0b6 h0g2 i0h0 e2e6"
)

/** The plans above, finished off by a player about as good as the former top level. Such a routine must not beat the computer as a matter of course. */
class XiangqiFormulaTest {
    private val rules = ChineseChessEngine()
    private val finisher = XqLevel(nodes = 350_000, maxDepth = 24, margin = 0, mood = 4, ttBits = 18, mateDepth = 4, glance = 0, proof = 20_000)
    private fun sq(s: String) = ChessPosition(s[0] - 'a', 9 - (s[1] - '0'))
    private fun gift(s: ChessState, m: ChessMove): Boolean {
        val after = s.afterCandidate(m)
        val v = { t: ChessPieceType -> when (t) { ChessPieceType.CHARIOT -> 9; ChessPieceType.CANNON, ChessPieceType.HORSE -> 4; ChessPieceType.SOLDIER -> 1; else -> 2 } }
        return rules.legalMoves(after).any { it.to == m.to && it.captured != null } && v(m.moved.type) > (m.captured?.let { v(it.type) } ?: 0) + 1
    }
    private fun game(plan: String, seed: Int, level: Int): Pair<Boolean, Int> {
        val g = ChineseChessGame(); val r = Random(seed); val todo = plan.split(' ').toMutableList()
        var n = 0
        while (g.status() == ChessGameStatus.ONGOING && n < 160) {
            if (g.state.sideToMove == ChessSide.RED) {
                val win = g.legalMoves().firstOrNull { rules.isCheckmate(g.state.afterCandidate(it)) }
                val next = todo.firstOrNull()?.let { rules.findMove(g.state, sq(it), sq(it.drop(2))) }
                if (win != null) g.play(win)
                else if (next != null && !gift(g.state, next) && !g.isInCheck(ChessSide.RED)) { todo.removeAt(0); g.play(next) }
                else { todo.removeFirstOrNull(); val m = XiangqiComputer(2, r, strength = finisher).choose(g.state, g.copy())!!; g.play(ChessPosition(m.fromX, m.fromY), ChessPosition(m.toX, m.toY)) }
            } else { val m = XiangqiComputer(level, r).choose(g.state, g.copy())!!; g.play(ChessPosition(m.fromX, m.fromY), ChessPosition(m.toX, m.toY)) }
            n++
        }
        return (g.status() == ChessGameStatus.RED_WON) to n
    }
    private fun run(level: Int, games: Int, mayLose: Int, mayLoseQuickly: Int) {
        val each = Integer.getInteger("formula.games", games)
        val out = formulas.entries.flatMap { (name, plan) -> (1..each).map { Triple(name, plan, it) } }.parallelStream()
            .map { (name, plan, seed) -> name to game(plan, seed, level) }.toList()
        val lost = out.filter { it.second.first }
        val quick = lost.count { it.second.second <= 50 }
        println("XIANGQI_FORMULA level=$level lost=${lost.size} of ${out.size}, within 25 moves=$quick " + lost.groupingBy { it.first }.eachCount())
        assertTrue(lost.size * 100 <= out.size * mayLose && quick * 100 <= out.size * mayLoseQuickly, "level $level lost ${lost.size} (quickly $quick) of ${out.size}")
    }
    @Test fun beginner() = run(0, 4, 65, 16)
    @Test fun standard() = run(1, 3, 25, 9)
    @Test fun advanced() = run(2, 1, 13, 0)
}
