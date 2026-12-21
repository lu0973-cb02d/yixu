package com.kc.board.shared.table

import com.kc.board.shared.games.chess.*

/**
 * The first moves of the usual openings, so that the computer brings its pieces out instead of chasing pawns, and
 * does not always answer alike. Squares are files a–i from red's left and ranks 0–9 from red's back rank. A line
 * also holds for its mirror image and for positions reached in another order.
 */
internal object XiangqiBook {
    val lines = listOf(
        // Central cannon against the screen horses
        "h2e2 h9g7 h0g2 i9h9 i0h0 b9c7 c3c4 g6g5 h0h6 h7i7 h6g6 i7i8 b0c2 d9e8",
        "h2e2 b9c7 h0g2 h9g7 i0h0 i9h9 g3g4 c6c5 b0a2 a6a5",
        "h2e2 h9g7 h0g2 b9c7 i0h0 i9h9 b0c2 g6g5 c3c4 c9e7",
        "h2e2 h9g7 h0g2 g6g5 i0h0 i9h9 c3c4 b9c7",
        // Same-direction and opposite cannons
        "h2e2 h7e7 h0g2 h9g7 i0h0 i9i8 h0h6 i8d8",
        "h2e2 h7e7 h0g2 h9g7 i0i1 i9h9 i1d1 b9c7",
        "h2e2 b7e7 h0g2 b9c7 i0h0 a9b9",
        // Sandwich horses
        "h2e2 b9c7 h0g2 h7f7 i0h0 h9g7 c3c4 g6g5",
        // Pawn openings
        "c3c4 b7c7 g0e2 h9g7",
        "c3c4 g6g5 b0c2 h9g7 h0i2 c9e7",
        "c3c4 h9g7 b0c2 g6g5 h2e2 b9c7 h0g2 i9h9",
        "c3c4 c9e7 b0c2 b9c7 h2e2 g6g5",
        // Elephant, horse and palace cannon openings
        "g0e2 g6g5 c3c4 h9g7 b0c2 b9c7",
        "g0e2 h7e7 h0g2 h9g7 i0h0 i9h9 b0c2 b9c7",
        "g0e2 h7f7 h0g2 h9g7 i0h0 i9h9 b0c2 g6g5",
        "h0g2 g6g5 c3c4 h9g7 b0c2 b9c7 g0e2 c9e7",
        "h2d2 h9g7 h0g2 i9h9 i0h0 b9c7 g3g4",
        "h2f2 b9c7 h0g2 h9g7 i0h0 i9h9 c3c4 g6g5"
    )

    private val moves: Map<String, Set<Int>> by lazy {
        val found = HashMap<String, MutableSet<Int>>()
        for (line in lines) {
            val game = ChineseChessGame()
            for (step in line.split(' ')) {
                val from = square(step[0], step[1])
                val to = square(step[2], step[3])
                val name = XqName(game.state)
                check(game.play(from, to)) { "the book has an illegal move: $step in $line" }
                found.getOrPut(name.key) { LinkedHashSet() } += name.move(from.index(), to.index())
            }
        }
        found
    }

    private fun square(file: Char, rank: Char) = ChessPosition(file - 'a', 9 - (rank - '0'))

    /** The book's moves here (none outside the book). */
    fun movesFor(state: ChessState, legal: List<ChessMove>): List<ChessMove> {
        if (state.ply >= 16) return emptyList()
        val name = XqName(state)
        val known = moves[name.key] ?: return emptyList()
        return legal.filter { name.move(it.from.index(), it.to.index()) in known }
    }

    /** Every book position with its moves, for tests. */
    fun check(visit: (ChessState, ChessMove) -> Unit) {
        for (line in lines) {
            val game = ChineseChessGame()
            for (step in line.split(' ')) {
                val move = game.legalMoves().single { it.from == square(step[0], step[1]) && it.to == square(step[2], step[3]) }
                visit(game.state, move)
                game.play(move)
            }
        }
    }
}
