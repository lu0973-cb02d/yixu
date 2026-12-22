package com.kc.board.shared.table

import com.kc.board.shared.games.chess.*
import kotlin.random.Random
import kotlin.test.*

class XiangqiMemoryTest {
    private val rules = ChineseChessEngine()
    private fun ChineseChessGame.play(m: TableAction.Move) = play(ChessPosition(m.fromX, m.fromY), ChessPosition(m.toX, m.toY))
    private fun TableAction.Move.mirror() = TableAction.Move(8 - fromX, fromY, 8 - toX, toY)
    private val attacker = XqLevel(nodes = 60_000, maxDepth = 24, margin = 0, mood = 0, ttBits = 16, mateDepth = 6, glance = 0, proof = 60_000)

    private class Played(val session: TableSession, val red: List<TableAction.Move>)

    /** Red follows [script] while it fits, then thinks for itself; the computer plays black with the same luck every time. */
    private fun game(level: Int, seed: Int, memory: XiangqiMemory, script: List<TableAction.Move> = emptyList()): Played {
        val session = TableSession(TableGame.XIANGQI)
        val luck = Random(seed)
        val red = ArrayList<TableAction.Move>()
        var onScript = true
        while (!session.finished && session.revision < 240) {
            val path = assertNotNull(com.kc.board.shared.ai.XiangqiQuestion.replay(session.encode())).game
            if (session.turnSeat == 0) {
                val next = script.getOrNull(red.size)?.takeIf { onScript }
                val move = if (next != null && path.copy().play(next)) next else {
                    onScript = false
                    assertNotNull(XiangqiComputer(2, Random(seed), strength = attacker).choose(path.state, path.copy()))
                }
                red += move
                assertTrue(session.apply(move, 0))
            } else assertTrue(session.apply(assertNotNull(XiangqiComputer(level, luck, memory).choose(path.state, path.copy())), 1))
        }
        return Played(session, red)
    }

    private fun lost(level: Int) = (1..40).asSequence().map { it to game(level, it, XiangqiMemory.EMPTY) }
        .first { it.second.session.winnerSeat == 0 }

    @Test fun aLostGameIsNeverLostTheSameWayAgain() {
        val (seed, first) = lost(0)
        // Without a memory, the same luck loses the same game.
        assertEquals(first.session.encode(), game(0, seed, XiangqiMemory.EMPTY, first.red).session.encode())
        var memory = XiangqiMemory.EMPTY.learn(first.session, 1)
        assertNotEquals(0, memory.size)
        val seen = hashSetOf(first.session.encode())
        var script = first.red
        var losses = 0
        repeat(10) {
            val again = game(0, seed, memory, script)
            if (again.session.winnerSeat == 0) {
                assertTrue(seen.add(again.session.encode()), "the same game was lost twice")
                losses++; script = again.red; memory = memory.learn(again.session, 1) }
        }
        println("XIANGQI_MEMORY lost $losses of 10 to a player who learns along, marks=${memory.size}")
    }

    @Test fun theMirrorImageCountsAsTheSameGame() {
        val (_, first) = lost(0)
        val memory = XiangqiMemory.EMPTY.learn(first.session, 1)
        val moves = assertNotNull(com.kc.board.shared.ai.XiangqiQuestion.replay(first.session.encode())).moves
        val mirrored = ChineseChessGame()
        var bans = 0
        for ((state, move) in moves) {
            val name = XqName(state)
            val twin = XqName(mirrored.state)
            assertEquals(name.key, twin.key)
            val a = name.move(move.from.index(), move.to.index())
            val image = TableAction.Move(move.from.x, move.from.y, move.to.x, move.to.y).mirror()
            val b = twin.move(image.fromY * 9 + image.fromX, image.toY * 9 + image.toX)
            assertEquals(a, b)
            if (memory.banned(twin, b)) {
                bans++
                for (level in 0..1) repeat(4) {
                    assertNotEquals(image, XiangqiComputer(level, Random(it), memory).choose(mirrored.state, mirrored.copy()))
                }
            }
            assertTrue(mirrored.play(image))
        }
        assertEquals(1, bans)
    }

    @Test fun survivesStorageAndIgnoresGamesItDidNotLose() {
        val (_, first) = lost(0)
        val memory = XiangqiMemory.EMPTY.learn(first.session, 1)
        assertEquals(memory.encode(), XiangqiMemory.decode(memory.encode()).encode())
        assertEquals(0, XiangqiMemory.decode("nonsense,=,a=b,x=-3").size)
        assertSame(memory, memory.learn(first.session, 0), "red won")
        assertSame(memory, memory.learn(TableSession(TableGame.XIANGQI), 1), "not finished")
    }

    /** Every defence, checked with the rules engine itself. */
    private fun mates(state: ChessState, move: ChessMove, depth: Int): Boolean {
        val after = state.afterCandidate(move)
        if (!rules.isInCheck(after, after.sideToMove)) return false
        return rules.legalMoves(after).all { reply ->
            val next = after.afterCandidate(reply)
            depth > 1 && rules.legalMoves(next).any { mates(next, it, depth - 1) }
        }
    }

    @Test fun matesFoundByChecksAreRealAndAreNotWalkedInto() {
        var found = 0
        var avoided = 0
        for (seed in 1..30) {
            val game = ChineseChessGame()
            val random = Random(seed)
            while (game.status() == ChessGameStatus.ONGOING && game.state.ply < 90) {
                val state = game.state
                val legal = game.legalMoves()
                val searcher = XqSearcher(state, XqConfig(2, 1000, 0, 10, true))
                val kill = searcher.mateByChecks(3, 20_000)
                if (kill != 0) {
                    val move = legal.single { it.from.index() == (kill and 127) && it.to.index() == ((kill shr 7) and 127) }
                    assertTrue(mates(state, move, 3), "seed $seed ply ${state.ply}: $move is no mate")
                    found++
                }
                val doomed = legal.filter { searcher.walksIntoMate(searcher.encodeRoot(it.from.index(), it.to.index()), 3, 20_000) }
                if (kill == 0 && doomed.isNotEmpty() && doomed.size < legal.size && avoided < 12) {
                    avoided++
                    val choice = assertNotNull(XiangqiComputer(0, Random(seed)).choose(state, game.copy()))
                    assertTrue(doomed.none { it.from == ChessPosition(choice.fromX, choice.fromY) && it.to == ChessPosition(choice.toX, choice.toY) },
                        "seed $seed ply ${state.ply}: the beginner walked into a mate")
                    // Even when every safe move is banned: a ban must not leave only the mates.
                    val name = XqName(state)
                    val bans = XiangqiMemory.decode((legal - doomed.toSet()).joinToString(",") { name.key + ":" + name.move(it.from.index(), it.to.index()) + "=100" })
                    val forced = assertNotNull(XiangqiComputer(0, Random(seed), bans).choose(state, game.copy()))
                    assertTrue(doomed.none { it.from == ChessPosition(forced.fromX, forced.fromY) && it.to == ChessPosition(forced.toX, forced.toY) },
                        "seed $seed ply ${state.ply}: a ban drove the beginner into a mate")
                }
                game.play(legal[random.nextInt(legal.size)])
            }
        }
        println("XIANGQI_MATES found=$found avoided=$avoided")
        assertTrue(found >= 10 && avoided >= 5, "found $found, avoided $avoided")
    }

    @Test fun aCancelledSearchStopsAtOnce() {
        val game = ChineseChessGame()
        val random = Random(5)
        repeat(20) { game.legalMoves().let { game.play(it[random.nextInt(it.size)]) } }
        val computer = XiangqiComputer(2, Random(1), cancelled = { true })
        assertNotNull(computer.choose(game.state, game.copy()))
        assertTrue(computer.lastNodes < 100_000, "${computer.lastNodes} nodes after being cancelled")
    }

    @Test fun theBookIsLegalAndVaries() {
        var positions = 0
        XiangqiBook.check { state, move -> positions++; assertTrue(move in XiangqiBook.movesFor(state, rules.legalMoves(state))) }
        assertTrue(positions > 100)
        val start = ChineseChessGame()
        assertTrue((1..40).map { XiangqiComputer(1, Random(it)).choose(start.state, start.copy()) }.toSet().size >= 5)
        start.play(TableAction.Move(7, 7, 4, 7))
        assertTrue((1..40).map { XiangqiComputer(1, Random(it)).choose(start.state, start.copy()) }.toSet().size >= 3)
    }
}
