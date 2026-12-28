package com.kc.board.shared.table

import com.kc.board.shared.games.gomoku.*
import com.kc.board.shared.games.ludo.*
import kotlin.random.Random
import kotlin.test.*

class TableSessionTest {
    @Test fun canonicalActionsRoundTripAndMalformedInputsAreRejected() {
        val moves = listOf(TableAction.Place(0,14), TableAction.Move(0,9,8,0), TableAction.Roll(6),
            TableAction.Fly(3), TableAction.Resign)
        for (move in moves) assertEquals(move, TableAction.decode(move.encode()))
        for (input in listOf("", "P0,1", "p00,1", "p15,1", "p-1,0", "m0,9,8,10", "d0", "d7", "f4", "r ", "p0", "d１"))
            assertNull(TableAction.decode(input), input)
    }

    @Test fun snapshotRejectsAnyCorruptOrUnauthorizedSuffix() {
        val base = TableSession(TableGame.GOMOKU)
        assertEquals(base.encode(), assertNotNull(TableSession.decode(base.encode())).encode())
        for (bad in listOf("", "KB1|GOMOKU|2", "KB2|LUDO|5", "KB2|XIANGQI|3", "KB2|LUDO|٢",
            base.encode()+"|1:p2,3", base.encode()+"|0:p2,3|1:p2,3", base.encode()+"|0:r|1:r", base.encode()+"|"))
            assertNull(TableSession.decode(bad), bad)
        assertFalse(base.apply(TableAction.Roll(3)))
        assertFalse(base.apply(TableAction.Place(-1,0)))
        assertFalse(base.apply(TableAction.Place(1,0), 1))
        assertEquals(0, base.revision)
        assertNull(base.lastActorSeat)
    }

    @Test fun offTurnResignationSurvivesReplayAndUndoForTwoSeatGames() {
        for (game in listOf(TableGame.GOMOKU, TableGame.XIANGQI)) {
            val session = TableSession(game)
            assertTrue(session.apply(TableAction.Resign, 1))
            assertTrue(session.finished)
            assertEquals(0, session.winnerSeat)
            val restored = assertNotNull(TableSession.decode(session.encode()))
            assertEquals(0, restored.winnerSeat)
            assertEquals(1, restored.lastActorSeat)
            assertEquals(setOf(1), restored.resignedSeats)
            if (game == TableGame.GOMOKU) assertEquals(GomokuStatus.RESIGNED, restored.gomoku!!.status)
            assertFalse(restored.apply(TableAction.Resign, 0))
            assertTrue(restored.undo())
            assertFalse(restored.finished)
            assertEquals(0, restored.turnSeat)
            assertNull(restored.lastActorSeat)
        }
    }

    @Test fun everyThrowIsKnownWithItsPlayer() {
        val session = TableSession(TableGame.LUDO, 3)
        for (value in listOf(2, 5, 6)) assertTrue(session.apply(TableAction.Roll(value)))
        val flown = checkNotNull(session.ludo)
        assertEquals(listOf(0 to 2, 1 to 5, 2 to 6), flown.throws.map { it.playerIndex to it.value })
        assertEquals(listOf(2, 5, 6), (0..2).map(flown::lastThrow))
        // A second throw in the same turn takes the place of the first, and a table loaded again still knows them.
        session.apply(TableAction.Fly(0)); session.apply(TableAction.Roll(3))
        val again = checkNotNull(checkNotNull(TableSession.decode(session.encode())).ludo)
        assertEquals(listOf(2, 5, 3), (0..2).map(again::lastThrow)); assertEquals(4, again.throws.size)
        assertEquals(0, checkNotNull(TableSession(TableGame.LUDO, 2).ludo).lastThrow(1))
    }

    @Test fun resigningPlanesLeaveTheTrackAndTheirSeatsAreSkipped() {
        val session = TableSession(TableGame.LUDO, 4)
        assertTrue(session.apply(TableAction.Roll(6)))
        assertTrue(session.apply(TableAction.Fly(0)))
        assertTrue(session.apply(TableAction.Roll(4)))
        assertTrue(session.apply(TableAction.Resign, 0))
        assertEquals(1,session.turnSeat)
        assertTrue(session.ludo!!.players[0].pieces.all { it.isInAirport })
        assertEquals(LudoTurnPhase.NEED_ROLL, session.ludo!!.phase)
        assertTrue(session.apply(TableAction.Resign, 2))
        assertEquals(2, session.lastActorSeat)
        assertTrue(session.apply(TableAction.Roll(1)))
        assertEquals(3, session.turnSeat)
        assertFalse(session.apply(TableAction.Resign, 2))
        assertEquals(1, session.lastActorSeat)
        assertTrue(session.apply(TableAction.Resign, 3))
        val restored = assertNotNull(TableSession.decode(session.encode()))
        assertTrue(restored.finished)
        assertEquals(1, restored.winnerSeat)
        assertEquals(session.ludo, restored.ludo)
        assertTrue(restored.undo())
        assertEquals(3, restored.turnSeat)
        assertFalse(restored.finished)
    }

    @Test fun flyingGamesSaveOnTheClassicRouteAndOldSavesKeepTheirs() {
        val session = TableSession(TableGame.LUDO, 2)
        assertTrue(session.apply(TableAction.Roll(6)))
        assertTrue(session.apply(TableAction.Fly(0)))
        assertTrue(session.encode().startsWith("KB3|LUDO|2|"))
        assertEquals(0, session.ludo!!.players[0].pieces[0].progress)
        assertNull(session.ludo!!.rules.trackIndex(LudoColor.RED, 0))
        val restored = assertNotNull(TableSession.decode(session.encode()))
        assertEquals(session.ludo, restored.ludo)
        // A game saved before the change replays on the route it was played on, and stays "KB2".
        val old = assertNotNull(TableSession.decode("KB2|LUDO|2|0:d6|0:f0"))
        assertTrue(old.legacyLudo)
        assertFalse(old.ludo!!.rules.classicRoute)
        assertEquals(0, old.ludo!!.rules.trackIndex(LudoColor.RED, old.ludo!!.players[0].pieces[0].progress))
        assertEquals("KB2|LUDO|2|0:d6|0:f0", old.encode())
        assertNull(TableSession.decode("KB3|GOMOKU|2"))
        assertTrue(TableSession(TableGame.GOMOKU).encode().startsWith("KB2|"))
    }

    @Test fun quickerFlyingGamesBeginWithAPlaneOutAndNeedFewerHome() {
        for (mode in LudoMode.entries) for (seed in 0 until 6) {
            val random = Random(seed)
            val session = TableSession(TableGame.LUDO, 4, mode = mode, first = seed % 4)
            assertEquals(seed % 4, session.turnSeat)
            assertTrue(session.ludo!!.players.all { p -> p.pieces.count { it.progress == 0 } == mode.outAtStart && p.pieces.size == 4 })
            var steps = 0
            while (!session.finished) {
                val state = session.ludo!!
                assertTrue(state.players.all { it.finishedCount < mode.homeToWin }, "a game goes on after ${mode.homeToWin} planes are home")
                assertTrue(session.apply(if (state.phase == LudoTurnPhase.NEED_ROLL) TableAction.Roll(random.nextInt(1, 7))
                    else TableAction.Fly(LudoEngine(state.rules).legalMoves(state).random(random))))
                assertTrue(++steps < 5000)
            }
            assertEquals(mode.homeToWin, session.ludo!!.players[session.winnerSeat!!].finishedCount)
            // Saved and sent as it is, a step back included.
            val copy = assertNotNull(TableSession.decode(session.encode()))
            assertEquals(session.ludo, copy.ludo)
            assertEquals(listOf(mode, seed % 4, session.hits), listOf(copy.mode, copy.first, copy.hits))
            assertEquals(session.encode(), copy.encode())
            assertTrue(copy.undo()); assertFalse(copy.finished)
            assertEquals(listOf(mode, seed % 4), listOf(copy.mode, copy.first))
        }
    }

    @Test fun onlyUnusualFlyingGamesAreWrittenInTheNewForm() {
        assertEquals("KB3|LUDO|3", TableSession(TableGame.LUDO, 3).encode())
        assertEquals("KB4|LUDO|3|2", TableSession(TableGame.LUDO, 3, first = 2).encode())
        assertEquals("KB4|LUDO|4|0q", TableSession(TableGame.LUDO, 4, mode = LudoMode.QUICK).encode())
        assertEquals("KB4|LUDO|2|1f", TableSession(TableGame.LUDO, 2, mode = LudoMode.FLASH, first = 1).encode())
        // Every game has one spelling, and nothing else has these fields.
        for (bad in listOf("KB4|LUDO|4", "KB4|LUDO|4|", "KB4|LUDO|4|0", "KB4|LUDO|4|4q", "KB4|LUDO|4|0x", "KB4|LUDO|4|q", "KB4|GOMOKU|2|1", "KB4|XIANGQI|2|0q", "KB3|LUDO|4|0q"))
            assertNull(TableSession.decode(bad), bad)
    }

    @Test fun planesSentBackAreCountedForTheOneWhoDidIt() {
        // Two seats a quarter of the loop apart: red's plane walks onto yellow's.
        val session = TableSession(TableGame.LUDO, 2, mode = LudoMode.QUICK)
        var hits = 0
        val random = Random(4)
        while (!session.finished) {
            val state = session.ludo!!
            if (state.phase == LudoTurnPhase.NEED_ROLL) { session.apply(TableAction.Roll(random.nextInt(1, 7))); continue }
            val me = session.turnSeat
            val before = state.players[1 - me].pieces.count { !it.isInAirport }
            val had = session.hits
            session.apply(TableAction.Fly(LudoEngine(state.rules).legalMoves(state).random(random)))
            val lost = before - session.ludo!!.players[1 - me].pieces.count { !it.isInAirport }
            hits += lost
            assertEquals(had[me] + lost, session.hits[me])
            assertEquals(had[1 - me], session.hits[1 - me])
        }
        assertTrue(hits > 0, "no plane was sent back in this game: choose another seed")
        assertEquals(hits, session.hits.sum())
    }

    @Test fun seedReplaysWholeFlyingGamesWithDeterministicDice() {
        var transitions = 0
        for (players in 2..4) for (seed in 0 until 8) {
            val random = Random(players * 100 + seed)
            val session = TableSession(TableGame.LUDO,players)
            val engine = LudoEngine()
            while (!session.finished && session.revision < 5000) {
                val state = session.ludo!!
                val action = if (state.phase == LudoTurnPhase.NEED_ROLL) TableAction.Roll(random.nextInt(1,7))
                    else TableAction.Fly(engine.legalMoves(state).random(random))
                assertTrue(session.apply(action))
            }
            assertTrue(session.finished)
            val replay = assertNotNull(TableSession.decode(session.encode()))
            assertEquals(session.winnerSeat, replay.winnerSeat)
            assertEquals(session.ludo, replay.ludo)
            assertEquals(session.encode(), replay.encode())
            transitions += session.revision
        }
        assertTrue(transitions > 5000)
    }

    /** Agreed in a room; versions before 2.3.0 are given the game without its end. */
    @Test fun anAgreedDrawEndsXiangqiAndIsKept() {
        val game = TableSession(TableGame.XIANGQI)
        assertTrue(game.apply(TableAction.Move(7, 7, 4, 7)))
        assertTrue(game.copyOf().apply(TableAction.Draw, 0)); assertTrue(game.apply(TableAction.Draw, 1))
        assertTrue(game.finished); assertNull(game.winnerSeat); assertTrue(game.drawAgreed); assertEquals(2, game.revision)
        assertEquals(TableAction.Move(7, 7, 4, 7), game.lastMove, "still marked on the board")
        assertFalse(game.apply(TableAction.Draw, 0)); assertFalse(game.apply(TableAction.Move(7, 2, 4, 2)))
        val text = game.encode(); val back = assertNotNull(TableSession.decode(text))
        assertEquals("KB2|XIANGQI|2|0:m7,7,4,7|1:=", text); assertEquals(text, back.encode()); assertTrue(back.drawAgreed && back.finished)
        assertEquals("KB2|XIANGQI|2|0:m7,7,4,7", game.encode(before230 = true))
        assertTrue(back.undo()); assertFalse(back.finished); assertFalse(back.drawAgreed); assertEquals(1, back.turnSeat)
        for (bad in listOf("KB2|GOMOKU|2|0:=", "KB3|LUDO|2|0:=", "KB2|XIANGQI|2|0:=|1:m7,2,4,2", "KB2|XIANGQI|2|0:==")) assertNull(TableSession.decode(bad), bad)
    }
    private fun TableSession.copyOf() = checkNotNull(TableSession.decode(encode()))

    /** 自动投 leaves the die alone after 悔一步, until something is done by hand. */
    @Test fun aStepTakenBackIsRememberedUntilTheNextOne() {
        val game = TableSession(TableGame.LUDO, 2)
        assertFalse(game.rewound)
        assertTrue(game.apply(TableAction.Roll(1))); assertFalse(game.rewound)
        assertTrue(game.undo()); assertTrue(game.rewound); assertEquals(0, game.revision)
        assertTrue(game.apply(TableAction.Roll(6))); assertFalse(game.rewound)
        assertTrue(game.undoToSeat(0)); assertTrue(game.rewound)
        assertFalse(TableSession.decode(game.encode())!!.rewound)
    }

    @Test fun sameJournalReproducesChessDrawAndThenBranchesAfterUndo() {
        val session = TableSession(TableGame.XIANGQI)
        repeat(2) {
            listOf(TableAction.Move(1,9,2,7), TableAction.Move(1,0,2,2),
                TableAction.Move(2,7,1,9), TableAction.Move(2,2,1,0)).forEach { assertTrue(session.apply(it)) }
        }
        val replay = assertNotNull(TableSession.decode(session.encode()))
        assertTrue(replay.finished)
        assertNull(replay.winnerSeat)
        assertTrue(replay.undo())
        assertTrue(replay.apply(TableAction.Move(0,3,0,4)))
        assertFalse(replay.finished)
        assertNotEquals(session.encode(),replay.encode())
    }

    @Test fun allAiLevelsTakeAWinBeforeBlockingAndCoverTheUniqueLongLineGap() {
        val line = listOf(0,1,2,4,5)
        fun game(defender: Boolean): GomokuGame {
            val board = GomokuGame(firstStone = if (defender) GomokuStone.WHITE else GomokuStone.BLACK)
            line.forEachIndexed { i, col ->
                board.place(GomokuPoint(0,col))
                board.place(GomokuPoint(10+i%3,2*i))
            }
            if (defender) board.place(GomokuPoint(14,14))
            return board
        }
        for (difficulty in 0..2) for (defender in listOf(false,true)) {
            val board = game(defender)
            assertEquals(GomokuPoint(0,3),GomokuAi(GomokuStone.BLACK, difficulty=difficulty).chooseMove(board))
            assertEquals(board.boardSnapshot(),board.copy().boardSnapshot())
        }
    }
}
