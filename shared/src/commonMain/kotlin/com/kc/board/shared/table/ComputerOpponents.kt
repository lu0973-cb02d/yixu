package com.kc.board.shared.table

import com.kc.board.shared.games.chess.*
import com.kc.board.shared.games.ludo.*
import kotlin.random.Random

/** How hard one level of the xiangqi computer thinks. */
internal class XqLevel(
    /** Nodes of the main search. */
    val nodes: Int,
    val maxDepth: Int,
    val margin: Int,
    val mood: Int,
    val ttBits: Int,
    /** Mates by checks alone: how many moves deep it looks for its own, and for the other side's. */
    val mateDepth: Int,
    /** Solver nodes for each candidate move, and for the move finally chosen. */
    val glance: Int,
    val proof: Int
)

/**
 * The built-in Xiangqi opponent. The search itself (iterative deepening PVS, quiescence,
 * transposition table, move ordering, check extension, pruning) lives in [XqSearcher]; this class
 * adds what keeps rehearsed attacks from working:
 *  - the rule verdicts (perpetual check/chase loss, repetition draw, warning) from the real game path;
 *  - the usual openings ([XiangqiBook]), picked at random;
 *  - at every level, no move that walks into a mate by checks alone, far beyond the search's own depth;
 *  - [memory]: what it lost with on this device is not played again.
 *
 * Effort is a number of nodes, the same on every device; [millis] only cuts it short on slow ones. Each search
 * values the pieces a little differently, so that equal positions do not always get the same answer. (Picking among
 * near-equal moves costs the stronger levels far more: the small losses add up over a game.)
 */
internal class XiangqiComputer(
    level: Int,
    private val random: Random = Random.Default,
    private val memory: XiangqiMemory = XiangqiMemory.EMPTY,
    private val millis: Int = 0,
    private val strength: XqLevel = LEVELS[level.coerceIn(0, 2)],
    private val cancelled: () -> Boolean = { false }
) {
    private val rules = ChineseChessEngine()
    /** Nodes searched by the last [choose], for tests and tuning. */
    var lastNodes = 0
        private set
    var lastDepth = 0
        private set

    private enum class Verdict { NORMAL, WIN, LOSS, DRAW, WARNED, LOOPING }

    /**
     * [path] must be a private copy of the real game: candidates are played and undone on it to
     * learn the rule verdict (repetition draw, perpetual-check or chase loss, warning, or the first round of such a loop).
     */
    fun choose(state: ChessState, path: ChineseChessGame? = null): TableAction.Move? {
        val all = rules.legalMoves(state)
        if (all.isEmpty()) return null
        val me = state.sideToMove
        val verdicts = HashMap<ChessMove, Verdict>()
        if (path != null) for (move in all) verdicts[move] = verdictOf(path, move, me)
        verdicts.entries.firstOrNull { it.value == Verdict.WIN }?.let { return it.key.toAction() }
        var legal = all.filter { verdicts[it] != Verdict.LOSS }.ifEmpty { all }
        if (legal.size == 1) return legal.first().toAction()

        val past = path?.repeatable()?.dropLast(1).orEmpty()
        val searcher = XqSearcher(state, XqConfig(maxDepth = strength.maxDepth, budget = strength.nodes, margin = strength.margin,
            ttBits = strength.ttBits, pruning = true, mood = strength.mood, quietChecks = true, millis = millis, cancelled = cancelled), past, random)
        fun code(move: ChessMove) = searcher.encodeRoot(move.from.index(), move.to.index())

        val kill = searcher.mateByChecks(strength.mateDepth, strength.proof)
        legal.firstOrNull { kill != 0 && code(it) == kill }?.let { return it.toAction() }

        val name = XqName(state)
        fun number(move: ChessMove) = name.move(move.from.index(), move.to.index())
        // Mate first: when only a banned move escapes it, that move is better than losing at once another way.
        legal = legal.filter { !searcher.walksIntoMate(code(it), strength.mateDepth, strength.glance) }.ifEmpty { legal }
        legal = legal.filter { !memory.banned(name, number(it)) }.ifEmpty { legal }
        XiangqiBook.movesFor(state, legal).let { if (it.isNotEmpty()) return it.random(random).toAction() }

        var chosen = legal.first()
        // The more thorough proof is only affordable for the move about to be played; a refuted one is replaced.
        for (attempt in 1..TRIES) {
            val roots = IntArray(legal.size) { code(legal[it]) }
            val kinds = IntArray(legal.size) {
                when (verdicts[legal[it]]) { Verdict.DRAW -> 2; Verdict.WARNED -> 3; Verdict.LOOPING -> 4; else -> 0 }
            }
            val best = searcher.searchRoot(roots, kinds, IntArray(legal.size) { memory.cost(name, number(legal[it])) })
            val move = legal[roots.indexOf(best)]
            if (attempt == 1) chosen = move
            if (legal.size == 1 || !searcher.walksIntoMate(best, strength.mateDepth + 2, strength.proof)) { chosen = move; break }
            legal = legal - move
        }
        lastNodes = searcher.nodes
        lastDepth = searcher.reachedDepth
        return chosen.toAction()
    }

    private fun ChessMove.toAction() = TableAction.Move(from.x, from.y, to.x, to.y)

    private fun verdictOf(path: ChineseChessGame, move: ChessMove, me: ChessSide): Verdict {
        if (path.losesByLoop(move)) return Verdict.LOSS
        if (!path.play(move)) return Verdict.NORMAL
        val status = path.status()
        val repetition = path.repetition
        val loop = if (status == ChessGameStatus.ONGOING && repetition == null) path.loop() else null
        path.undo()
        val won = if (me == ChessSide.RED) ChessGameStatus.RED_WON else ChessGameStatus.BLACK_WON
        return when {
            status == won -> Verdict.WIN
            status == ChessGameStatus.DRAW -> Verdict.DRAW
            status != ChessGameStatus.ONGOING || repetition?.lossSide == me -> Verdict.LOSS
            repetition?.warnedSide == me -> Verdict.WARNED
            loop?.offender == me -> Verdict.LOOPING
            else -> Verdict.NORMAL
        }
    }

    companion object {
        private const val TRIES = 4
        /** About a twentieth of a pawn: enough to change the choice between equals, not enough to cost strength. */
        private const val MOOD = 4
        val LEVELS = listOf(
            XqLevel(nodes = 70_000, maxDepth = 12, margin = 0, mood = 2 * MOOD, ttBits = 16, mateDepth = 5, glance = 2_500, proof = 30_000),
            XqLevel(nodes = 350_000, maxDepth = 24, margin = 0, mood = MOOD, ttBits = 18, mateDepth = 6, glance = 4_000, proof = 80_000),
            XqLevel(nodes = 2_000_000, maxDepth = 40, margin = 0, mood = MOOD, ttBits = 20, mateDepth = 8, glance = 12_000, proof = 400_000)
        )
        /** For the hint given to AI models: the server may be answering several tables at once. */
        val HINT = XqLevel(nodes = 350_000, maxDepth = 24, margin = 0, mood = MOOD, ttBits = 18, mateDepth = 6, glance = 4_000, proof = 80_000)
    }
}

internal fun flightComputer(state: LudoGameState, level: Int, random: Random): TableAction? {
    if (state.phase == LudoTurnPhase.NEED_ROLL) return TableAction.Roll(random.nextInt(1, 7))
    if (state.phase != LudoTurnPhase.NEED_MOVE) return null
    val rules = state.rules
    val engine = LudoEngine(rules)
    val legal = engine.legalMoves(state)
    if (legal.isEmpty()) return null
    if (level == 0) return TableAction.Fly(legal.random(random))
    val seat = state.currentPlayerIndex
    fun progress(piece: LudoPiece): Int = when {
        piece.isFinished -> rules.finishProgress + 35
        piece.isInAirport -> -12
        else -> piece.progress
    }
    val chosen = legal.maxByOrNull { id ->
        val next = (engine.move(state, id) as LudoMoveResult.Accepted).state
        var score = 0
        for ((i, player) in next.players.withIndex()) {
            val previous = state.players[i]
            for ((n, plane) in player.pieces.withIndex()) {
                val delta = progress(plane) - progress(previous.pieces[n])
                score += if (i == seat) delta * 3 else -delta * 2
            }
        }
        if (next.currentPlayerIndex == seat) score += 8
        if (next.winnerIndex == seat) score += 1000
        if (level >= 2) {
            val me = next.players[seat]
            val target = rules.trackIndex(me.player.color, me.pieces[id].progress)
            if (target != null && target !in rules.safeTrackIndices) {
                for ((i, opponent) in next.players.withIndex()) if (i != seat) {
                    for (enemy in opponent.pieces) {
                        val origin = rules.trackIndex(opponent.player.color, enemy.progress) ?: continue
                        val distance = (target - origin + rules.trackLength) % rules.trackLength
                        if (distance in 1..6) score -= 8 + me.pieces[id].progress / 5
                    }
                }
            }
        }
        score
    } ?: return null
    return TableAction.Fly(chosen)
}
