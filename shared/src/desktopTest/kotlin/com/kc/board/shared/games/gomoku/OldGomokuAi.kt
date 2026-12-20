package com.kc.board.shared.games.gomoku

/** The computer before 2.0.9, kept to measure against. All levels finish or stop an immediate five. Search only mutates its private board. */
internal class OldGomokuAi(
    private val stone: GomokuStone,
    private val radius: Int = 2,
    private val difficulty: Int = 1,
    private val random: kotlin.random.Random = kotlin.random.Random.Default
) {
    init { require(radius in 1..4 && difficulty in 0..2) }

    fun chooseMove(game: GomokuGame): GomokuPoint? {
        if (game.isFinished || game.turn != stone) return null
        val center = game.size / 2
        if (game.moveCount == 0) return GomokuPoint(center, center)
        val search = Search(game, radius)
        val own = if (stone == GomokuStone.BLACK) 1 else 2
        val opponent = 3 - own
        val moves = search.ranked(own)
        if (moves.isEmpty()) return null
        val chosen = moves.firstOrNull { it.attack >= WIN } ?: moves.firstOrNull { it.defence >= WIN } ?: when {
            difficulty == 0 && random.nextDouble() < 0.38 -> moves[random.nextInt(minOf(3, moves.size))]
            difficulty == 2 -> moves.take(8).maxBy { candidate ->
                search.board[candidate.at] = own
                val replies = search.ranked(opponent).take(4)
                val worst = replies.minOfOrNull { reply ->
                    search.board[reply.at] = opponent
                    val continuation = search.bestAttack(own)
                    search.board[reply.at] = 0
                    candidate.score - reply.attack * 85 / 100 + continuation * 55 / 100
                } ?: candidate.score
                search.board[candidate.at] = 0
                worst
            } 
            else -> moves.first()
        }
        return search.point(chosen.at)
    }

    private data class Candidate(val at: Int, val attack: Int, val defence: Int, val distance: Int) {
        val score = attack + defence * 85 / 100
    }

    /** A one-cell border stops all four rays without extra objects in the search loop. */
    private class Search(game: GomokuGame, radius: Int) {
        private val size = game.size
        private val stride = size + 2
        val board = IntArray(stride * stride) { -1 }
        private val directions = intArrayOf(1, stride, stride + 1, stride - 1)
        private val candidates: IntArray

        init {
            val near = BooleanArray(board.size)
            for (r in 0 until size) for (c in 0 until size) board[(r + 1) * stride + c + 1] = 0
            for (move in game.moves) {
                val p = move.point
                board[(p.row + 1) * stride + p.column + 1] = if (move.stone == GomokuStone.BLACK) 1 else 2
                for (r in maxOf(0, p.row - radius)..minOf(size - 1, p.row + radius)) {
                    for (c in maxOf(0, p.column - radius)..minOf(size - 1, p.column + radius)) {
                        near[(r + 1) * stride + c + 1] = true
                    }
                }
            }
            candidates = board.indices.filter { near[it] && board[it] == 0 }.toIntArray()
        }

        fun point(at: Int) = GomokuPoint(at / stride - 1, at % stride - 1)
        fun ranked(side: Int): List<Candidate> {
            val centre = size / 2 + 1
            return candidates.asSequence().filter { board[it] == 0 }.map { at ->
                Candidate(at, score(at, side), score(at, 3 - side),
                    kotlin.math.abs(at / stride - centre) + kotlin.math.abs(at % stride - centre))
            }.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.distance }.thenBy { it.at }).toList()
        }

        fun bestAttack(side: Int): Int {
            var best = 0
            for (at in candidates) if (board[at] == 0) {
                best = maxOf(best, score(at, side))
                if (best >= WIN) return WIN
            }
            return best
        }

        private fun score(at: Int, side: Int): Int {
            var value = 0
            for (d in directions) {
                var positive = at + d
                var negative = at - d
                var length = 1
                while (board[positive] == side) { length++; positive += d }
                while (board[negative] == side) { length++; negative -= d }
                if (length >= GomokuGame.WIN_LENGTH) return WIN
                val open = (if (board[positive] == 0) 1 else 0) + (if (board[negative] == 0) 1 else 0)
                if (open != 0) value += when (length) {
                    4 -> if (open == 2) 100_000 else 12_000
                    3 -> if (open == 2) 8_000 else 800
                    2 -> if (open == 2) 800 else 80
                    else -> if (open == 2) 40 else 8
                }
            }
            return value
        }
    }

    private companion object { const val WIN = 1_000_000 }
}
