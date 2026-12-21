package com.kc.board.shared.table

import com.kc.board.shared.games.chess.*

/** A position's name, the same for a position and its mirror image. */
internal class XqName(state: ChessState) {
    val key: String
    private val mirrored: Boolean
    private val symmetric: Boolean

    init {
        var a1 = 0; var a2 = 0; var b1 = 0; var b2 = 0
        for (i in 0 until 90) {
            val p = state.board[i] ?: continue
            val code = p.type.ordinal + 1 + if (p.side == ChessSide.RED) 0 else 8
            val j = flip(i)
            a1 = a1 xor XqTables.zob1[code * 90 + i]; a2 = a2 xor XqTables.zob2[code * 90 + i]
            b1 = b1 xor XqTables.zob1[code * 90 + j]; b2 = b2 xor XqTables.zob2[code * 90 + j]
        }
        symmetric = a1 == b1 && a2 == b2
        mirrored = b1 < a1 || b1 == a1 && b2 < a2
        fun hex(v: Int) = v.toUInt().toString(16)
        key = (if (state.sideToMove == ChessSide.RED) "r" else "b") + if (mirrored) hex(b1) + "." + hex(b2) else hex(a1) + "." + hex(a2)
    }

    /** A move in this position (board indices), the same number for the mirrored move in the mirrored position. */
    fun move(from: Int, to: Int): Int {
        val plain = from * 90 + to
        val other = flip(from) * 90 + flip(to)
        return if (symmetric) minOf(plain, other) else if (mirrored) other else plain
    }

    companion object { fun flip(i: Int) = i - i % 9 + 8 - i % 9 }
}

/**
 * What the computer has learned from the xiangqi games it lost on this device. In every lost game one of its moves
 * is never played again: the last one made while its position was still sound. The other moves of that game
 * become a little less attractive each time. So no sequence of moves can beat it twice, nor can its mirror image;
 * when the replies to a position run out, the blame moves back to the move that led there.
 *
 * Immutable; [encode] is what the app and the web page keep.
 */
class XiangqiMemory private constructor(private val marks: Map<String, Int>) {
    val size: Int get() = marks.size

    internal fun banned(name: XqName, move: Int): Boolean = (marks[name.key + ":" + move] ?: 0) >= BANNED
    /** Points off for a move that was part of lost games. */
    internal fun cost(name: XqName, move: Int): Int = minOf((marks[name.key + ":" + move] ?: 0) % BANNED, 6) * 12

    /** With the lesson of [session], when the computer at [seat] has lost a xiangqi game on the board; otherwise this. */
    fun learn(session: TableSession, seat: Int): XiangqiMemory {
        if (session.game != TableGame.XIANGQI || !session.finished || session.winnerSeat == null || session.winnerSeat == seat) return this
        if (seat in session.resignedSeats) return this
        return learn(com.kc.board.shared.ai.XiangqiQuestion.replay(session.encode())?.moves ?: return this,
            if (seat == 0) ChessSide.RED else ChessSide.BLACK)
    }

    internal fun learn(moves: List<Pair<ChessState, ChessMove>>, side: ChessSide): XiangqiMemory {
        val rules = ChineseChessEngine()
        val mine = moves.filter { it.first.sideToMove == side }
        if (mine.isEmpty()) return this
        val names = mine.map { XqName(it.first) }
        fun code(i: Int) = names[i].move(mine[i].second.from.index(), mine[i].second.to.index())
        fun open(i: Int): Boolean {
            val legal = rules.legalMoves(mine[i].first)
            val closed = legal.count { banned(names[i], names[i].move(it.from.index(), it.to.index())) }
            return legal.size - closed > 1 && closed < REPLIES
        }
        var blame = -1
        for (i in mine.indices.reversed()) {
            if (!open(i)) continue
            blame = i
            val state = mine[i].first
            val searcher = XqSearcher(state, XqConfig(maxDepth = 5, budget = 5000, margin = 0, ttBits = 12, pruning = true))
            val legal = rules.legalMoves(state)
            searcher.searchRoot(IntArray(legal.size) { searcher.encodeRoot(legal[it].from.index(), legal[it].to.index()) }, IntArray(legal.size))
            if (searcher.rootValue > SOUND) break
        }
        val next = LinkedHashMap(marks)
        for (i in mine.indices) {
            val key = names[i].key + ":" + code(i)
            val old = next.remove(key) ?: 0 // put again at the end: the newest are kept longest
            next[key] = (if (old >= BANNED || i == blame) BANNED else 0) + minOf(old % BANNED + 1, BANNED - 1)
        }
        if (next.size > LIMIT) {
            // Marks of one lost game fade first; what must never be played again goes last.
            val spare = next.entries.filter { it.value < BANNED }.map { it.key } + next.entries.filter { it.value >= BANNED }.map { it.key }
            spare.take(next.size - LIMIT).forEach(next::remove)
        }
        return XiangqiMemory(next)
    }

    fun encode(): String = marks.entries.joinToString(",") { it.key + "=" + it.value }

    companion object {
        private const val BANNED = 100
        private const val REPLIES = 4
        private const val SOUND = -150
        private const val LIMIT = 3000
        val EMPTY = XiangqiMemory(emptyMap())

        fun decode(text: String?): XiangqiMemory {
            if (text.isNullOrEmpty()) return EMPTY
            val marks = LinkedHashMap<String, Int>()
            for (entry in text.split(',')) {
                val value = entry.substringAfter('=', "").toIntOrNull() ?: continue
                if (value > 0) marks[entry.substringBefore('=')] = value
            }
            return XiangqiMemory(marks)
        }
    }
}
