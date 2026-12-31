package com.kc.board.ui

import androidx.compose.runtime.MonotonicFrameClock
import com.kc.board.shared.games.ludo.*
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import com.kc.board.shared.table.TableSession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightScriptTest {
    private fun session(vararg actions: Pair<Int, TableAction>, players: Int = 2) =
        TableSession(TableGame.LUDO, players).also { s -> actions.forEach { (seat, a) -> check(s.apply(a, seat)) { "rejected $a" } } }

    @Test fun takeOffIsOneHopToTheTakeOffPoint() {
        val s = session(0 to TableAction.Roll(6))
        val before = s.ludo!!
        val (steps, after) = previewScript(before, 0)!!
        val hop = steps.single() as FlightStep.Hops
        assertEquals(listOf(0), hop.progresses)
        assertEquals(FlightGeometry.shapeCentre(FlightGeometry.takeOff(0)), hop.points.single())
        assertEquals(0, after.players[0].pieces[0].progress)
    }

    @Test fun ordinaryMoveHopsEverySquareThenJumpsOnItsOwnColour() {
        // Red takes off, then rolls 2: progress 0 -> 2 lands on a red square and jumps to 6.
        val s = session(0 to TableAction.Roll(6), 0 to TableAction.Fly(0), 0 to TableAction.Roll(2))
        val (steps, after) = previewScript(s.ludo!!, 0)!!
        val hops = steps[0] as FlightStep.Hops
        assertEquals(listOf(1, 2), hops.progresses)
        val jump = steps[1] as FlightStep.Jump
        assertEquals(flightRoute[2], jump.from)
        assertEquals(flightRoute[6], jump.to)
        assertEquals(6, after.players[0].pieces[0].progress)
    }

    @Test fun animationScriptMatchesTheLogOfAnAppliedMove() {
        val s = session(0 to TableAction.Roll(6), 0 to TableAction.Fly(0), 0 to TableAction.Roll(2))
        val before = s.ludo!!
        check(s.apply(TableAction.Fly(0), 0))
        val events = newEvents(before.eventLog, s.ludo!!.eventLog)
        assertTrue(events.first() is LudoEvent.Moved)
        val script = flightScript(before, events)
        assertEquals(listOf(FlightStep.Hops::class, FlightStep.Jump::class), script.map { it::class })
    }

    @Test fun newEventsHandlesACappedLog() {
        val a = LudoEvent.Rolled(0, 1); val b = LudoEvent.Rolled(1, 2); val c = LudoEvent.Rolled(0, 3); val d = LudoEvent.Rolled(1, 4)
        assertEquals(listOf(d), newEvents(listOf(a, b, c), listOf(b, c, d)))
        assertEquals(listOf(c, d), newEvents(listOf(a, b), listOf(a, b, c, d)))
        assertEquals(emptyList<LudoEvent>(), newEvents(listOf(a, b), listOf(a, b)))
    }

    @Test fun logLinesDescribeEachRollNewestFirst() {
        val s = session(0 to TableAction.Roll(6), 0 to TableAction.Fly(0), 0 to TableAction.Roll(3), 0 to TableAction.Fly(0))
        val lines = describeFlightLog(s.ludo!!)
        assertEquals("红方掷出 3 · 1 号机 前进 3 格", lines[0])
        assertTrue(lines[1], lines[1].startsWith("红方掷出 6 · 1 号机 起飞"))
    }

    @Test fun captureBecomesAReturnToTheHangar() {
        // Build a capture with the engine directly: yellow sits where red lands.
        val engine = LudoEngine()
        var state = engine.newGame(listOf(LudoPlayer("RED", LudoColor.RED), LudoPlayer("YELLOW", LudoColor.YELLOW)))
        val redTrack = state.rules.startIndices.getValue(LudoColor.RED)
        val yellowStart = state.rules.startIndices.getValue(LudoColor.YELLOW)
        // Yellow plane 0 on red's progress 3 (not a jump square, not safe).
        val yellowProgress = ((redTrack + 3 - yellowStart) % 52 + 52) % 52
        state = state.copy(
            players = listOf(
                state.players[0].copy(pieces = state.players[0].pieces.mapIndexed { i, p -> if (i == 0) p.copy(progress = 0) else p }),
                state.players[1].copy(pieces = state.players[1].pieces.mapIndexed { i, p -> if (i == 0) p.copy(progress = yellowProgress) else p }),
            ),
            phase = LudoTurnPhase.NEED_MOVE, lastRoll = 3,
        )
        val (steps, after) = previewScript(state, 0)!!
        val back = steps.filterIsInstance<FlightStep.Return>().single()
        assertEquals(listOf(PlaneKey(1, 0)), back.planes)
        assertEquals(hangarSlot(1, 0), back.to.single())
        assertEquals(LudoPiece.YARD, after.players[1].pieces[0].progress)
    }

    /** The engine calls a plane that has arrived Int.MAX_VALUE; counting squares up to that ended the app. */
    @Test fun theLastMoveEndsOnItsRestingPlace() {
        for (rules in listOf(LudoRules.standard(), LudoRules.legacy())) {
            val start = LudoEngine(rules).newGame(listOf(LudoPlayer("RED", LudoColor.RED), LudoPlayer("GREEN", LudoColor.GREEN)))
            val near = rules.finishProgress - 3
            val state = start.copy(
                players = start.players.mapIndexed { i, p -> if (i > 0) p else p.copy(pieces = p.pieces.map { if (it.id == 2) it.copy(progress = near) else it }) },
                phase = LudoTurnPhase.NEED_MOVE, lastRoll = 3,
            )
            val (steps, after) = previewScript(state, 2)!!
            val hops = steps[0] as FlightStep.Hops
            assertEquals(listOf(near + 1, near + 2, near + 3), hops.progresses)
            assertEquals(finishSlot(0, 2), hops.points.last())
            assertEquals(FlightStep.Finish(listOf(PlaneKey(0, 2)), 0), steps[1])
            assertTrue(after.players[0].pieces[2].isFinished)
        }
    }

    /** Somebody gives up out of turn with every plane still in the hangar: the new state looks just like the old one, and is taken over all the same. */
    @Test fun givingUpWithEveryPlaneInTheHangarHoldsNobodyUp() = runBlocking {
        val s = TableSession(TableGame.LUDO, 4)
        val before = s.ludo!!
        check(s.apply(TableAction.Resign, 2))
        val after = s.ludo!!
        assertEquals(before, after); assertTrue(before !== after)
        val motion = FlightMotion()
        motion.shown = before
        motion.play(before, after, true)
        assertSame(after, motion.shown); assertFalse(motion.busy)
    }

    /** In a room the next move may come while this one still plays: the board goes on from where this one ends, not from before it. */
    @Test fun aMoveThatComesEarlyStartsWhereTheLastOneEnds() {
        val clock = object : MonotonicFrameClock {
            var now = 0L
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R { delay(1); now += 16_000_000; return onFrame(now) }
        }
        runBlocking(clock) {
            val engine = LudoEngine(LudoRules.standard())
            val a = engine.newGame(LudoColor.entries.map { LudoPlayer(it.name, it) })
            val b = (engine.roll(a, 1) as LudoRollResult.Rolled).state
            val c = (engine.roll(b, 2) as LudoRollResult.Rolled).state
            val motion = FlightMotion()
            val first = launch { motion.play(a, b, true) }
            while (motion.dieTumble == 0f) delay(1)
            assertSame(a, motion.shown)
            first.cancel()
            // As on screen: the next one begins before the one cut short has cleaned up.
            val second = launch(start = CoroutineStart.UNDISPATCHED) { motion.play(b, c, true) }
            assertSame(b, motion.shown)
            while (motion.dieSeat != 1) delay(1)
            assertSame(b, motion.shown); assertTrue(motion.busy)
            second.join()
            assertSame(c, motion.shown); assertFalse(motion.busy); assertEquals(2, motion.dieFace)
        }
    }

    @Test fun dockDieSurvivesPassingAndSnapsBackOnUndoWithoutAnimation() = runBlocking {
        val game = session()
        val start = game.ludo!!
        val motion = FlightMotion()
        motion.snapTo(start)
        assertEquals(-1, motion.dieSeat)
        assertEquals(0, motion.dieFace)
        check(game.apply(TableAction.Roll(2), 0))
        val red = game.ludo!!
        motion.play(start, red, false)
        check(game.apply(TableAction.Roll(5), 1))
        motion.play(red, game.ludo!!, false)
        assertEquals(0, game.turnSeat)
        assertEquals(1, motion.dieSeat)
        assertEquals(5, motion.dieFace)
        assertFalse(motion.dieRolling)
        assertFalse(motion.busy)
        motion.snapTo(red)
        assertEquals(0, motion.dieSeat)
        assertEquals(2, motion.dieFace)
        motion.snapTo(start)
        assertEquals(0, motion.dieFace)
        assertEquals(-1, motion.dieSeat)
    }

    @Test fun aSlowFirstFrameLeavesTimeForTheDieToTurnWithoutAnUnboundedDelay() {
        for (gapMs in listOf(16L, 580L, 5_000L)) {
            val motion = FlightMotion()
            val angles = mutableSetOf<Float>()
            var elapsedMs = 0L
            val clock = object : MonotonicFrameClock {
                private var frames = 0
                override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                    elapsedMs += when (frames++) { 0 -> 0L; 1 -> gapMs; else -> 16L }
                    angles += motion.dieTumble
                    check(frames < 100)
                    return onFrame(elapsedMs * 1_000_000)
                }
            }
            val game = session()
            val before = game.ludo!!
            check(game.apply(TableAction.Roll(2), 0))
            runBlocking(clock) { motion.play(before, game.ludo!!, true) }
            assertEquals(2, motion.dieFace)
            assertFalse(motion.dieRolling)
            if (gapMs < 1_000L) assertTrue("gap=$gapMs, frames=$angles", angles.size >= 20)
            if (gapMs == 16L) assertTrue(elapsedMs in 620L..636L)
            assertTrue(elapsedMs <= maxOf(1_136L, gapMs))
        }
    }

    @Test fun earlyPlaneMoveDoesNotFreezeAnIntermediateFaceOnTheSharedDie() {
        val clock = object : MonotonicFrameClock {
            var now = 0L
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(1)
                now += 16_000_000
                return onFrame(now)
            }
        }
        runBlocking(clock) {
            val game = session(0 to TableAction.Roll(1))
            val red = game.ludo!!
            check(game.apply(TableAction.Roll(6), 1))
            val yellow = game.ludo!!
            check(game.apply(TableAction.Fly(0), 1))
            val launched = game.ludo!!
            val motion = FlightMotion()
            val roll = launch { motion.play(red, yellow, true) }
            kotlinx.coroutines.withTimeout(3_000) {
                while (!motion.dieRolling || motion.dieTumble == 0f) delay(1)
            }
            assertEquals(1, motion.dieSeat)
            roll.cancel()
            val move = launch(start = CoroutineStart.UNDISPATCHED) { motion.play(yellow, launched, true) }
            assertEquals(6, motion.dieFace)
            assertEquals(1, motion.dieSeat)
            assertFalse(motion.dieRolling)
            move.join()
            assertSame(launched, motion.shown)
            assertEquals(6, motion.dieFace)
            assertEquals(0f, motion.dieTumble, 0f)
        }
    }

    /** Whole games, to the last plane of the winner: every move gives a short script, in the log and in the preview. */
    @Test fun wholeGamesPlayToTheEnd() {
        val colours = LudoColor.entries
        for (seed in 1..40) {
            val random = kotlin.random.Random(seed)
            val rules = when (seed % 4) { 0 -> LudoRules.legacy(); 1 -> LudoRules(bounceAtHome = true); 2 -> LudoRules(stackMode = LudoStackMode.GROUP); else -> LudoRules.standard() }
            val engine = LudoEngine(rules, random)
            var state = engine.newGame(colours.take(2 + seed % 3).map { LudoPlayer(it.name, it) })
            var arrived = 0; var moves = 0
            while (state.phase != LudoTurnPhase.GAME_OVER) {
                check(++moves < 20_000) { "seed $seed never ends" }
                val before = state
                state = if (before.phase == LudoTurnPhase.NEED_ROLL) (engine.rollRandom(before) as LudoRollResult.Rolled).state
                else {
                    val legal = engine.legalMoves(before)
                    legal.forEach { check(previewScript(before, it)!!.first.sumOf { s -> (s as? FlightStep.Hops)?.points?.size ?: 0 } <= 6) }
                    (engine.move(before, legal.random(random)) as LudoMoveResult.Accepted).state
                }
                val script = flightScript(before, newEvents(before.eventLog, state.eventLog))
                assertTrue("seed $seed", script.sumOf { (it as? FlightStep.Hops)?.points?.size ?: 0 } <= 6)
                arrived += script.filterIsInstance<FlightStep.Finish>().sumOf { it.planes.size }
                assertTrue(describeFlightLog(state).isNotEmpty())
            }
            assertEquals("seed $seed", state.players.sumOf { it.finishedCount }, arrived)
            assertTrue(state.players[state.winnerIndex!!].allFinished)
        }
    }
}
