package com.kc.board.net

import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import com.kc.board.shared.table.TableSession
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 悔棋 and 求和 in a room: one player asks, the other decides, and whoever watches on an older version still can. */
class RoomAskTest {
    private val instance = "0135789abcdef0"
    private var clock = 9_000_000L

    /** Puts the room together from what it is sent, as the apps and the page do. */
    private class Guest(val name: String, private val identity: RoomIdentity = RoomIdentity.create()) : FlushingLink {
        val sent = mutableListOf<Update>()
        var token = ""; var state = RoomState(); var level = 0; private var match = 0
        override fun send(bytes: ByteArray) {
            val update = checkNotNull(RoomWire.update(bytes)) { "undecodable frame" }
            sent += update
            when (update) {
                is Update.Roster -> {
                    token = update.token
                    val board = state.table.takeIf { match == update.match && update.state.phase == RoomPhase.PLAYING }
                    match = update.match; state = update.state.copy(table = board, asks = state.asks, level = RoomLevel.NOW)
                }
                is Update.Snapshot -> {
                    // What 2.2.0 and older could not read would throw them out of the room.
                    if (level < RoomLevel.ASKS) assertFalse(update.encoded, update.encoded.contains(":="))
                    state = state.copy(table = checkNotNull(TableSession.decode(update.encoded)))
                }
                is Update.Step -> {
                    if (level < RoomLevel.ASKS) assertTrue(update.action != TableAction.Draw)
                    val board = checkNotNull(state.table)
                    assertEquals(board.revision + 1, update.revision)
                    assertTrue(board.apply(update.action, update.seat))
                }
                is Update.Extra -> if (update.kind == Update.Extra.ASK) state = state.copy(asks = checkNotNull(RoomAsks.decode(update.data)))
                else -> Unit
            }
        }
        override fun close() {}
        override fun closeAfterFlush() {}
        val seat get() = state.mySeat
        val board get() = checkNotNull(state.table)
        val mine get() = state.asks.mine
        fun errors() = sent.filterIsInstance<Update.Error>().map { it.reason }
        fun join(code: String, c: Update.Challenge, watching: Boolean) =
            Request.Join(code, name, token, watching, "p0", c.instance, identity.publicKey, identity.sign(code, c.instance, c.nonce, token))
    }

    private fun room(game: TableGame) = RoomAuthority("1234", game, 2, "服务器", watching = true, now = { clock }, instance = instance,
        random = Random(5), onHost = {}).also { it.detachHost() }

    private fun RoomAuthority.come(guest: Guest, level: Int = RoomLevel.NOW, watching: Boolean = false): Guest {
        issueChallenge(guest)
        if (level > 0) able(guest, level)
        guest.level = level; guest.state = guest.state.copy(asks = RoomAsks.NONE)
        connect(guest, guest.join("1234", guest.sent.filterIsInstance<Update.Challenge>().last(), watching))
        return guest
    }

    /** Two players at a board that has begun; the one who sits first moves first. */
    private fun play(game: TableGame, secondLevel: Int = RoomLevel.NOW): Triple<RoomAuthority, Guest, Guest> {
        val r = room(game); val a = r.come(Guest("小明")); val b = r.come(Guest("小红"), secondLevel)
        for (g in listOf(a, b)) r.handle(g, Request.Ready(true))
        r.handle(a, Request.Start)
        return Triple(r, a, b)
    }

    private fun RoomAuthority.move(who: Guest, action: TableAction) = handle(who, Request.Play(matchId, who.board.revision, action))
    private fun RoomAuthority.answer(who: Guest, accept: Boolean) = handle(who, Request.Reply(checkNotNull(who.state.asks.open).id, accept))
    private fun m(x: Int, y: Int, toX: Int, toY: Int) = TableAction.Move(x, y, toX, toY)
    private fun p(row: Int, column: Int) = TableAction.Place(row, column)

    // ---- 求和 ----

    @Test fun aDrawNeedsBothOfThem() {
        val (r, a, b) = play(TableGame.XIANGQI)
        val w = r.come(Guest("观众"), watching = true)
        r.move(a, m(7, 7, 4, 7)); r.move(b, m(7, 0, 6, 2))
        r.handle(a, Request.Ask(AskKind.DRAW))
        for (g in listOf(a, b, w)) assertEquals(RoomAsk(1, AskKind.DRAW, 0), g.state.asks.open)
        assertTrue(checkNotNull(a.state.question()).mine); assertTrue(checkNotNull(b.state.question()).forMe)
        assertEquals("对手求和", b.state.question()!!.title); assertEquals("小明求和", w.state.question()!!.title)
        assertFalse(a.board.finished)
        // Neither the one who asks nor somebody who watches can say yes, nor can a move be passed off as an agreement.
        r.answer(a, true); r.answer(w, true); r.move(a, TableAction.Draw); r.move(b, TableAction.Draw)
        assertFalse(a.board.finished); assertEquals("和棋要双方同意", b.errors().single())
        r.answer(b, true)
        for (g in listOf(a, b, w)) {
            assertTrue(g.board.finished); assertNull(g.board.winnerSeat); assertTrue(g.board.drawAgreed)
            assertNull(g.state.question()); assertTrue(g.mine.isEmpty())
        }
        val sheet = a.sent.filterIsInstance<Update.Scores>().last().encoded
        assertTrue(sheet, sheet.contains("第 1 局：双方同意和棋")); assertTrue(sheet, !sheet.contains("胜"))
        // Another game follows as after any other end.
        for (g in listOf(a, b)) r.handle(g, Request.Ready(true))
        r.handle(a, Request.Start)
        assertFalse(a.board.finished); assertEquals(RoomAsks(mine = mapOf(AskKind.UNDO to AskBar.NOTHING, AskKind.DRAW to null)), a.state.asks)
    }

    @Test fun whoWasDeclinedPlaysOnBeforeOfferingAgain() {
        val (r, a, b) = play(TableGame.XIANGQI)
        r.handle(a, Request.Ask(AskKind.DRAW)); r.answer(b, false)
        assertEquals(AskEnd.REFUSED, a.state.asks.end); assertEquals("对手不同意求和", a.state.asks.outcome(a.seat)); assertNull(b.state.asks.outcome(b.seat))
        // Pawns only, so that nothing is repeated.
        val wait = listOf(0, 2, 4).map { x -> m(x, 6, x, 5) to m(x, 3, x, 4) }
        for ((mine, theirs) in wait) {
            assertEquals(AskBar.REFUSED, a.mine[AskKind.DRAW]); assertNull("the other one may offer", b.mine[AskKind.DRAW])
            clock += RoomAuthority.ASK_PAUSE; r.handle(a, Request.Ask(AskKind.DRAW))
            assertEquals("对手刚才没同意，再走几步才能求和", a.errors().last()); assertNull(a.state.asks.open)
            r.move(a, mine); r.move(b, theirs)
        }
        assertTrue(AskKind.DRAW in a.mine); assertNull(a.mine[AskKind.DRAW])
        // The offer stands while whoever made it moves; moving on instead of answering declines it.
        r.handle(a, Request.Ask(AskKind.DRAW)); r.move(a, m(6, 6, 6, 5)); clock += RoomAuthority.CROSSING
        assertEquals(AskKind.DRAW, b.state.asks.open?.kind)
        r.move(b, m(6, 3, 6, 4))
        assertNull(b.state.asks.open); assertEquals("对手继续走棋，没有同意和棋", a.state.asks.outcome(a.seat)); assertEquals(AskBar.REFUSED, a.mine[AskKind.DRAW])
    }

    @Test fun onlyXiangqiKnowsADrawByAgreement() {
        val (r, a, b) = play(TableGame.GOMOKU)
        r.move(a, p(7, 7)); r.handle(a, Request.Ask(AskKind.DRAW))
        assertNull(a.state.asks.open); assertEquals(setOf(AskKind.UNDO), a.mine.keys); assertEquals(setOf(AskKind.UNDO), b.mine.keys)
        assertFalse(TableSession(TableGame.GOMOKU).apply(TableAction.Draw)); assertFalse(TableSession(TableGame.LUDO).apply(TableAction.Draw))
    }

    // ---- 悔棋 ----

    @Test fun aMoveIsTakenBackOnlyWithConsent() {
        val (r, a, b) = play(TableGame.GOMOKU)
        assertEquals(AskBar.NOTHING, a.mine[AskKind.UNDO])
        r.move(a, p(7, 7)); r.move(b, p(7, 8)); r.move(a, p(0, 0))
        r.handle(a, Request.Ask(AskKind.UNDO))
        assertEquals("同意就退回一步", checkNotNull(b.state.question()).detail); assertEquals(3, b.board.revision)
        r.answer(b, true)
        for (g in listOf(a, b)) { assertEquals(2, g.board.revision); assertEquals(0, g.board.turnSeat) }
        assertEquals("对手同意悔棋，请重新走", a.state.asks.outcome(a.seat)); assertEquals("已同意悔棋，等对手重走", b.state.asks.outcome(b.seat))
        // The game goes on from there, move by move, for everybody; a move meant for the board as it was does not count.
        r.handle(a, Request.Play(r.matchId, 3, p(1, 1)))
        assertEquals("局面已更新，请重新选择", a.errors().last())
        r.move(a, p(8, 8)); r.move(b, p(7, 9))
        assertEquals(a.board.encode(), b.board.encode()); assertEquals(4, a.board.revision)
        // On one's own turn the reply goes back too.
        clock += RoomAuthority.ASK_PAUSE; r.handle(a, Request.Ask(AskKind.UNDO))
        assertEquals("同意就退回两步", checkNotNull(b.state.question()).detail)
        r.answer(b, true)
        assertEquals(2, a.board.revision); assertEquals(0, a.board.turnSeat); assertEquals(a.board.encode(), b.board.encode())
        // As far back as there are moves of one's own.
        clock += RoomAuthority.ASK_PAUSE; r.handle(a, Request.Ask(AskKind.UNDO)); r.answer(b, true)
        assertEquals(0, a.board.revision); assertEquals(AskBar.NOTHING, a.mine[AskKind.UNDO]); assertEquals(AskBar.NOTHING, b.mine[AskKind.UNDO])
        clock += RoomAuthority.ASK_PAUSE; r.handle(b, Request.Ask(AskKind.UNDO))
        assertEquals("你还没有走过棋", b.errors().last())
    }

    @Test fun aRefusalHoldsUntilOnesNextMove() {
        val (r, a, b) = play(TableGame.XIANGQI)
        r.move(a, m(7, 7, 4, 7))
        r.handle(a, Request.Ask(AskKind.UNDO)); r.answer(b, false)
        assertEquals(1, a.board.revision); assertEquals(AskBar.REFUSED, a.mine[AskKind.UNDO]); assertNull("求和 is another matter", a.mine[AskKind.DRAW])
        r.move(b, m(7, 2, 4, 2)); assertEquals(AskBar.REFUSED, a.mine[AskKind.UNDO])
        r.move(a, m(4, 7, 7, 7)); assertTrue(AskKind.UNDO in a.mine); assertNull(a.mine[AskKind.UNDO])
    }

    @Test fun goingOnSettlesTheQuestion() {
        val (r, a, b) = play(TableGame.GOMOKU)
        r.move(a, p(7, 7)); r.handle(a, Request.Ask(AskKind.UNDO)); clock += RoomAuthority.CROSSING; r.move(b, p(7, 8))
        assertNull(a.state.asks.open); assertEquals("对手先走了棋，要悔棋请再提一次", a.state.asks.outcome(a.seat))
        // Overtaken, not refused: they may ask again at once, and get both moves back.
        r.handle(a, Request.Ask(AskKind.UNDO)); r.answer(b, true)
        assertEquals(0, a.board.revision)
        r.move(a, p(7, 7)); r.move(b, p(7, 8))
        clock += RoomAuthority.ASK_PAUSE; r.handle(a, Request.Ask(AskKind.UNDO)); r.move(a, p(9, 9))
        assertNull(b.state.asks.open); assertEquals("对手收回了悔棋", b.state.asks.outcome(b.seat)); assertNull(a.state.asks.outcome(a.seat))
    }

    @Test fun aQuestionIsTakenBackForgottenOrLeftBehind() {
        val (r, a, b) = play(TableGame.XIANGQI)
        r.handle(a, Request.Ask(AskKind.DRAW)); val first = checkNotNull(b.state.asks.open)
        assertEquals("one at a time", AskBar.OPEN, b.mine[AskKind.DRAW])
        r.answer(a, false)
        assertNull(b.state.asks.open); assertEquals("对手收回了求和", b.state.asks.outcome(b.seat))
        r.handle(a, Request.Ask(AskKind.DRAW)); assertEquals("刚刚收回，稍等一下再提", a.errors().last())
        clock += RoomAuthority.ASK_PAUSE; r.handle(a, Request.Ask(AskKind.DRAW))
        // An answer to the question before does not count for this one.
        r.handle(b, Request.Reply(first.id, true)); assertFalse(a.board.finished)
        clock += RoomAuthority.ASK_TIME - 1; r.tick(); assertEquals(2, b.state.asks.open?.id)
        clock += 1; r.tick(); assertNull(b.state.asks.open); assertEquals("对手没有回应", a.state.asks.outcome(a.seat))
        assertNull("nobody said no", a.mine[AskKind.DRAW])
        // Gone while a question is open: it is over, and those who come back are not told of what they missed.
        r.handle(a, Request.Ask(AskKind.DRAW)); r.disconnect(b)
        assertNull(a.state.asks.open); assertEquals(AskBar.AWAY, a.mine[AskKind.DRAW])
        r.come(b)
        assertNull(b.state.asks.last); assertTrue(AskKind.DRAW in a.mine); assertNull(a.mine[AskKind.DRAW])
        clock += RoomAuthority.ASK_PAUSE; r.handle(a, Request.Ask(AskKind.DRAW)); r.disconnect(a); r.come(a); r.answer(b.also { assertNull(it.state.asks.open) }, a)
    }

    @Test fun whoeverComesInMeanwhileHearsHowItEnds() {
        val (r, a, b) = play(TableGame.XIANGQI)
        r.handle(a, Request.Ask(AskKind.DRAW)); r.answer(b, false)
        val early = r.come(Guest("先到"), watching = true)
        assertEquals("nothing of what is over", RoomAsks.NONE, early.state.asks)
        r.handle(b, Request.Ask(AskKind.DRAW))
        val late = r.come(Guest("后到"), watching = true)
        assertEquals("小红求和", checkNotNull(late.state.question()).title)
        r.answer(a, false)
        for (g in listOf(early, late)) { assertNull(g.state.asks.open); assertEquals(2, g.state.asks.last?.id); assertEquals(AskEnd.REFUSED, g.state.asks.end) }
    }

    private fun RoomAuthority.answer(b: Guest, a: Guest) {
        // Nothing is open any more, and nothing happens.
        handle(b, Request.Reply(4, true)); assertFalse(a.board.finished)
    }

    @Test fun nothingIsAskedOnceTheGameIsOver() {
        val (r, a, b) = play(TableGame.XIANGQI)
        r.handle(b, Request.Ask(AskKind.DRAW)); r.move(a, TableAction.Resign)
        for (g in listOf(a, b)) { assertTrue(g.board.finished); assertNull(g.state.asks.open); assertTrue(g.mine.isEmpty()); assertNull("the end says enough", g.state.asks.outcome(g.seat)) }
        r.answerAll(a, b); assertEquals(1, a.board.winnerSeat)
        r.handle(a, Request.Ask(AskKind.UNDO)); assertNull(b.state.asks.open)
    }

    /** Whoever is asked gives up, wins or loses the game with the next move instead: nothing is said of the question then. */
    @Test fun theEndOfTheGameNeedsNoWordOnTheQuestion() {
        for (resigns in listOf(false, true)) for (asker in 0..1) {
            val (r, a, b) = play(TableGame.GOMOKU)
            for (i in 0..3) { r.move(a, p(7, i)); r.move(b, p(9, i)) }
            val from = listOf(a, b)[asker]
            r.handle(from, Request.Ask(AskKind.UNDO)); clock += RoomAuthority.CROSSING
            if (resigns) r.move(listOf(b, a)[asker], TableAction.Resign) else r.move(a, p(7, 4))
            for (g in listOf(a, b)) { assertTrue(g.board.finished); assertNull(g.state.asks.open); assertNull(g.state.asks.outcome(g.seat)) }
        }
    }

    /** A move that was on its way when the question came says nothing about it: its player could not have seen it. */
    @Test fun aMoveThatCrossesTheQuestionIsNoAnswer() {
        val (r, a, b) = play(TableGame.XIANGQI)
        r.move(a, m(0, 6, 0, 5)); r.handle(a, Request.Ask(AskKind.UNDO)); clock += RoomAuthority.CROSSING - 1; r.move(b, m(0, 3, 0, 4))
        assertEquals("同意就退回两步", checkNotNull(b.state.question()).detail); r.answer(b, true); assertEquals(0, a.board.revision)
        r.move(a, m(2, 6, 2, 5)); r.handle(a, Request.Ask(AskKind.DRAW)); r.move(b, m(2, 3, 2, 4))
        assertEquals(AskKind.DRAW, b.state.asks.open?.kind); r.move(a, m(4, 6, 4, 5)); clock += RoomAuthority.CROSSING; r.move(b, m(4, 3, 4, 4))
        assertNull(b.state.asks.open); assertEquals(AskBar.REFUSED, a.mine[AskKind.DRAW])
    }

    @Test fun pressedTwiceItIsAskedOnce() {
        val (r, a, b) = play(TableGame.XIANGQI)
        r.move(a, m(0, 6, 0, 5)); repeat(3) { r.handle(a, Request.Ask(AskKind.UNDO)) }
        assertTrue(a.errors().isEmpty()); assertEquals(1, b.state.asks.open?.id)
        r.handle(a, Request.Ask(AskKind.DRAW)); assertEquals("先等这次有结果", a.errors().single())
        // Gone with their question: the other one sees that they are, and need not be told more.
        r.disconnect(a); assertNull(b.state.asks.open); assertNull(b.state.asks.outcome(b.seat))
    }

    private fun RoomAuthority.answerAll(vararg guests: Guest) { for (g in guests) for (id in 1..3) handle(g, Request.Reply(id, true)) }

    // ---- older versions ----

    @Test fun anOlderVersionIsNotAskedAndTheOtherIsToldWhy() {
        for (level in 0..1) {
            val (r, a, b) = play(TableGame.XIANGQI, level)
            r.move(a, m(7, 7, 4, 7))
            assertEquals(AskBar.OLD, a.mine[AskKind.UNDO]); assertEquals("对手的弈叙还是旧版本，更新后才能悔棋", a.mine[AskKind.UNDO]!!.text(AskKind.UNDO))
            r.handle(a, Request.Ask(AskKind.UNDO)); assertNull(a.state.asks.open)
            assertTrue(b.sent.none { it is Update.Extra && it.kind == Update.Extra.ASK })
        }
    }

    @Test fun whoeverWatchesOnAnOlderVersionStillCan() {
        for (level in 0..1) {
            val (r, a, b) = play(TableGame.XIANGQI)
            val old = r.come(Guest("旧版"), level, watching = true)
            r.move(a, m(7, 7, 4, 7)); r.move(b, m(7, 2, 4, 2))
            r.handle(a, Request.Ask(AskKind.UNDO)); r.answer(b, true)
            assertEquals(a.board.encode(), old.board.encode()); assertEquals(0, old.board.revision)
            r.move(a, m(1, 7, 4, 7)); assertEquals(1, old.board.revision)
            clock += RoomAuthority.ASK_PAUSE; r.handle(b, Request.Ask(AskKind.DRAW)); r.answer(a, true)
            assertTrue(a.board.finished); assertFalse(old.board.finished); assertTrue("called off, as far as it knows", old.state.endedEarly)
            assertEquals("双方同意和棋", old.errors().single())
            r.handle(old, Request.Sync); assertEquals(1, old.board.revision)
            // One who comes only now, too.
            val late = r.come(Guest("后来"), level, watching = true)
            assertEquals(1, late.board.revision); assertTrue(late.state.endedEarly)
            for (g in listOf(a, b)) r.handle(g, Request.Ready(true))
            r.handle(a, Request.Start)
            assertFalse(old.state.endedEarly); assertEquals(0, old.board.revision)
        }
    }

    @Test fun aRoomOnAPhoneAsksItsOwnerToo() {
        var state = RoomState()
        val r = RoomAuthority("1234", TableGame.GOMOKU, 2, "房主", now = { clock }, instance = instance, onHost = { state = it })
        val b = r.come(Guest("小红"))
        r.handle(null, Request.Ready(true)); r.handle(b, Request.Ready(true)); r.handle(null, Request.Start)
        r.handle(null, Request.Play(1, 0, p(7, 7))); r.move(b, p(7, 8))
        val before = state.table
        r.handle(b, Request.Ask(AskKind.UNDO))
        assertTrue(checkNotNull(state.question()).forMe); assertEquals(AskBar.OPEN, state.asks.mine[AskKind.UNDO])
        r.handle(null, Request.Reply(state.asks.open!!.id, true))
        assertEquals(1, state.revision); assertEquals(1, state.table!!.revision); assertEquals(b.board.encode(), state.table!!.encode())
        assertTrue("another board: nothing on the screen goes on from the one before", before !== state.table)
        clock += RoomAuthority.ASK_PAUSE; r.handle(null, Request.Ask(AskKind.UNDO)); r.answer(b, false)
        assertEquals("对手不同意悔棋", state.asks.outcome(state.mySeat))
    }
}
