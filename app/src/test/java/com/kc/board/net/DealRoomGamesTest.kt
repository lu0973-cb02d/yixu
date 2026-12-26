package com.kc.board.net

import com.kc.board.shared.deal.DealGames
import com.kc.board.shared.deal.DealSession
import com.kc.board.shared.deal.doudizhu.DoudizhuComputer
import com.kc.board.shared.deal.doudizhu.DoudizhuPhase
import com.kc.board.shared.deal.doudizhu.DoudizhuViewCodec
import com.kc.board.shared.deal.holdem.HoldemComputer
import com.kc.board.shared.deal.holdem.HoldemMove
import com.kc.board.shared.deal.holdem.HoldemStreet
import com.kc.board.shared.deal.holdem.HoldemViewCodec
import com.kc.board.shared.deal.mahjong.MahjongComputer
import com.kc.board.shared.deal.mahjong.MahjongPhase
import com.kc.board.shared.deal.mahjong.MahjongViewCodec
import com.kc.board.shared.deal.mahjong.MeldType
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaComputer
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaPhase
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaViewCodec
import com.kc.board.shared.score.ScoreBook
import com.kc.board.shared.score.ScoreKind
import com.kc.board.shared.table.TableGame
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class GameLink : RoomLink {
    val sent = mutableListOf<Update>()
    override fun send(bytes: ByteArray) { sent += checkNotNull(RoomWire.update(bytes)) { "undecodable frame" } }
    override fun close() {}
    fun lastView() = sent.filterIsInstance<Update.Deal>().lastOrNull()
    fun scores() = sent.filterIsInstance<Update.Scores>().lastOrNull()?.let { ScoreBook.decode(it.encoded) }
}

/**
 * Every deal game runs through the same host flow: a host and a guest play with computer fill-in, each deciding
 * only from the view their own device received, until several hands have been settled into the shared score sheet.
 */
class DealRoomGamesTest {
    private val instance = "0135789abcdef0"
    private var clock = 9_000_000L
    private var host = RoomState()
    private val queued = mutableListOf<Pair<Long, () -> Unit>>()

    private fun room(game: TableGame, seats: Int) =
        RoomAuthority("4321", game, seats, "房主", now = { clock }, instance = instance,
            rules = DealGames.defaultRules(game), fillComputers = true, random = Random(11),
            post = { delay, block -> queued += (clock + delay) to block }, onHost = { host = it }).also { it.refresh() }

    private fun join(room: RoomAuthority, name: String, watching: Boolean = false, token: String = "", id: RoomIdentity = RoomIdentity.create()): GameLink {
        val link = GameLink()
        room.issueChallenge(link)
        room.able(link, RoomLevel.NOW)
        val c = link.sent.filterIsInstance<Update.Challenge>().last()
        room.connect(link, Request.Join("4321", name, token, watching, "p0", instance, id.publicKey, id.sign("4321", c.instance, c.nonce, token)))
        return link
    }

    private fun drain(limit: Int = 400) {
        var n = 0
        while (queued.isNotEmpty() && n++ < limit) {
            val next = queued.minBy { it.first }
            queued.remove(next)
            clock = maxOf(clock, next.first)
            next.second()
        }
    }

    /** Chips added by computer top-ups: old entries fold into `carried`, where zero-sum results cancel out. */
    private fun topUps(): Int = checkNotNull(host.scores).let { book ->
        val adjustments = book.entries.filter { it.kind == ScoreKind.ADJUST }
        assertTrue(adjustments.all { it.note == "电脑补充筹码" })
        book.carried.sum() + adjustments.sumOf { it.deltas.sum() }
    }

    /** Plays [rounds] decision rounds; [decide] turns an encoded seat view into a move (or null when not this seat's turn). */
    private fun play(game: TableGame, seats: Int, rounds: Int, decide: (String, Random) -> String?, check: (guestView: String) -> Unit = {}): RoomAuthority {
        val r = room(game, seats)
        val guest = join(r, "小明")
        r.handle(null, Request.Ready(true)); r.handle(guest, Request.Ready(true))
        assertTrue(host.canStart)
        r.start()
        assertEquals(RoomPhase.PLAYING, host.phase)
        val random = Random(5)
        // Stop once enough hands are in: if both people go broke the computers play on alone, hand after hand.
        for (round in 0 until rounds) {
            if ((host.scores?.rounds ?: 0) >= 12) break
            host.deal?.let { v -> decide(v, random)?.let { r.handle(null, Request.Act(host.matchId, host.dealRevision, it)) } }
            guest.lastView()?.let { v -> check(v.view); decide(v.view, random)?.let { r.handle(guest, Request.Act(host.matchId, v.revision, it)) } }
            drain()
        }
        val book = checkNotNull(host.scores)
        assertTrue("$game should settle several hands, got ${book.rounds}", book.rounds >= 3)
        // Only computer top-ups (logged as adjustments) add chips; everything else is zero-sum.
        assertEquals(topUps(), book.totals.sum())
        assertEquals(book.totals, checkNotNull(guest.scores()).totals)
        return r
    }

    @Test fun zhajinhuaRoomPlaysPrivatelyAndKeepsChipsBalanced() {
        var sawHidden = false
        play(TableGame.ZHAJINHUA, 4, 400, { text, random ->
            ZhajinhuaViewCodec.decode(text)?.let { ZhajinhuaComputer.decide(it, 1, random)?.encode() }
        }) { text ->
            val v = checkNotNull(ZhajinhuaViewCodec.decode(text))
            assertEquals(1, v.viewer)
            if (v.phase == ZhajinhuaPhase.BETTING && v.round == 1 && v.log.none { "比牌" in it }) {
                for (seat in v.seats) if (seat.seat != 1) assertNull("others' cards must stay hidden", seat.cards)
                sawHidden = true
            }
        }
        assertTrue(sawHidden)
        // Chips only move between seats: balances plus pot always equal the starting total.
        val view = checkNotNull(ZhajinhuaViewCodec.decode(checkNotNull(host.deal)))
        // Settled tables keep showing the pot that has already been paid out.
        val inPot = if (view.phase == ZhajinhuaPhase.SETTLED) 0 else view.pot
        assertEquals(4 * view.rules.initialBalance + topUps(), view.seats.sumOf { it.balance } + inPot)
    }

    @Test fun doudizhuRoomKeepsHandsPrivateAndScoresZeroSum() {
        var checked = 0
        play(TableGame.DOUDIZHU, 3, 600, { text, random ->
            DoudizhuViewCodec.decode(text)?.let { DoudizhuComputer.decide(it, 1, random)?.encode() }
        }) { text ->
            val v = checkNotNull(DoudizhuViewCodec.decode(text))
            assertEquals(1, v.viewer)
            if (v.phase != DoudizhuPhase.SETTLED) {
                for (seat in v.seats) assertNull("hands stay hidden until the end", seat.revealed)
                if (v.phase == DoudizhuPhase.BIDDING) assertTrue("kitty hidden while bidding", v.kitty.isEmpty())
                checked++
            }
        }
        assertTrue(checked > 0)
    }

    @Test fun holdemRoomHidesHoleCardsAndConservesChips() {
        var checked = 0
        play(TableGame.HOLDEM, 5, 600, { text, random ->
            HoldemViewCodec.decode(text)?.let { HoldemComputer.decide(it, 1, random)?.encode() }
        }) { text ->
            val v = checkNotNull(HoldemViewCodec.decode(text))
            assertEquals(1, v.viewer)
            if (v.street != HoldemStreet.SETTLED) {
                for (seat in v.seats) if (seat.seat != 1) assertNull("hole cards stay hidden before showdown", seat.cards)
                checked++
            }
        }
        assertTrue(checked > 0)
        val view = checkNotNull(HoldemViewCodec.decode(checkNotNull(host.deal)))
        // While settled the pots stay on show although the chips have already moved into the stacks.
        val inPots = if (view.street == HoldemStreet.SETTLED) 0 else view.pots.sumOf { it.amount }
        assertEquals(5 * view.rules.initialBalance + topUps(), view.seats.sumOf { it.stack } + inPots)
    }

    @Test fun mahjongRoomOfFourKeepsTilesPrivateAndScoresZeroSum() {
        val r = room(TableGame.MAHJONG, 4)
        val guests = listOf("小明", "小红", "小刚").map { join(r, it) }
        r.handle(null, Request.Ready(true)); guests.forEach { r.handle(it, Request.Ready(true)) }
        r.start()
        assertEquals(RoomPhase.PLAYING, host.phase)
        assertTrue(host.computers.isEmpty())
        val random = Random(5)
        var checked = 0
        var adjustRefused = false
        var round = 0
        while ((host.scores?.rounds ?: 0) < 6 && round++ < 3000) {
            val seats = listOf<GameLink?>(null) + guests
            for ((seat, link) in seats.withIndex()) {
                val text = (if (link == null) host.deal else link.lastView()?.view) ?: continue
                val v = checkNotNull(MahjongViewCodec.decode(text))
                assertEquals(seat, v.viewer)
                if (v.phase != MahjongPhase.SETTLED) {
                    for (other in v.seats) {
                        assertNull("concealed tiles stay hidden", other.revealed)
                        if (other.seat != seat) for (m in other.melds) if (m.type == MeldType.AN_GANG) assertEquals(1, m.tiles.size)
                    }
                    assertEquals(v.seats[seat].handCount, v.myHand.size + if (v.drawn == null) 0 else 1)
                    checked++
                    if (!adjustRefused) {
                        assertTrue(host.inPlay() && !host.mayAdjust(0))
                        adjustRefused = true
                    }
                }
                val move = MahjongComputer.decide(v, 1, random)?.encode() ?: continue
                val revision = if (link == null) host.dealRevision else checkNotNull(link.lastView()).revision
                r.handle(link, Request.Act(host.matchId, revision, move))
            }
            drain()
        }
        val book = checkNotNull(host.scores)
        assertTrue("several hands should settle, got ${book.rounds}", book.rounds >= 6)
        assertTrue(checked > 0 && adjustRefused)
        assertEquals(0, book.totals.sum())
        for (guest in guests) assertEquals(book.totals, checkNotNull(guest.scores()).totals)
    }

    @Test fun someoneWhoLeftTheirHandCannotSeeAnotherOneBeforeItEnds() {
        val r = room(TableGame.DOUDIZHU, 3)
        val guest = join(r, "小明")
        r.handle(null, Request.Ready(true)); r.handle(guest, Request.Ready(true))
        r.start()
        assertEquals(setOf(2), host.computers)
        r.handle(guest, Request.Leave)                       // saw seat 2's neighbour's cards, now back as a stranger
        val back = join(r, "小明", watching = true)
        r.handle(back, Request.TakeOver(2))
        assertTrue("another computer seat stays closed until the hand ends", 2 in host.computers)
        assertTrue(back.sent.filterIsInstance<Update.Error>().isNotEmpty())
        assertEquals(DealSession.PUBLIC, checkNotNull(DoudizhuViewCodec.decode(checkNotNull(back.lastView()).view)).viewer)
        r.handle(back, Request.TakeOver(1))                  // the seat they left is still theirs to take
        assertEquals(1, checkNotNull(DoudizhuViewCodec.decode(checkNotNull(back.lastView()).view)).viewer)
    }

    @Test fun droppedPlayerWhoseSeatWasTakenCannotSeeAnotherHandEither() {
        val r = room(TableGame.HOLDEM, 4)
        val id = RoomIdentity.create()
        val guest = join(r, "小明", id = id)
        val token = guest.sent.filterIsInstance<Update.Roster>().last().token
        r.handle(null, Request.Ready(true)); r.handle(guest, Request.Ready(true))
        r.start()
        r.disconnect(guest)
        clock += RoomAuthority.GRACE + 1; r.tick()
        val watcher = join(r, "小红", watching = true)
        r.handle(watcher, Request.TakeOver(1))
        val back = join(r, "小明", token = token, id = id)
        r.handle(back, Request.TakeOver(2))
        val hand = checkNotNull(HoldemViewCodec.decode(checkNotNull(host.deal)))
        if (hand.street != HoldemStreet.SETTLED) assertTrue(2 in host.computers)
    }

    /**
     * People out of chips are not in the hand, and computers play on without a pause: the host tops them up at once.
     * Nobody playing the hand can be changed.
     */
    @Test fun whoeverIsOutOfChipsIsToppedUpDuringTheHand() {
        val r = room(TableGame.HOLDEM, 4)
        val guest = join(r, "小明")
        fun view() = checkNotNull(HoldemViewCodec.decode(checkNotNull(host.deal)))
        fun guestAct(move: String) = r.handle(guest, Request.Act(host.matchId, checkNotNull(guest.lastView()).revision, move))
        r.handle(null, Request.Ready(true)); r.handle(guest, Request.Ready(true))
        r.start()
        var guard = 0
        while (view().street != HoldemStreet.SETTLED && guard++ < 60) {
            drain()
            if (view().active == 0) r.handle(null, Request.Act(host.matchId, host.dealRevision, HoldemMove.Fold.encode()))
            if (view().active == 1) guestAct(HoldemMove.Fold.encode())
        }
        assertEquals(HoldemStreet.SETTLED, view().street)
        r.handle(null, Request.Adjust(0, -view().seats[0].stack, "更正"))
        guestAct(HoldemMove.Next.encode())
        guard = 0
        while (view().active != 1 && guard++ < 200) {
            assertTrue("nothing left to happen", queued.isNotEmpty())
            drain(1)
        }
        // The guest is to act in a hand the host has no chips for.
        val hand = view().hand
        assertTrue(host.inPlay() && view().seats[0].broke)
        assertEquals(listOf(true, false), listOf(0, 1).map(host::mayAdjust))
        assertNull(host.scoresLocked())
        val stack = view().seats[1].stack
        r.handle(null, Request.Adjust(1, 100, "补"))
        assertEquals(stack, view().seats[1].stack)
        assertTrue(host.message.contains("对局进行中不能调整"))
        // One tap does it, once: the chips are there, the hand goes on, and there is nothing left to refill.
        var asked = 0
        checkNotNull(host.topUp(800) { seat, delta, note -> asked++; r.handle(null, Request.Adjust(seat, delta, note)) })()
        assertEquals(1, asked)
        assertEquals(800, view().seats[0].stack)
        assertEquals(hand to 1, view().hand to view().active)
        assertNull(host.topUp(800) { _, _, _ -> })
        val book = checkNotNull(host.scores)
        assertEquals(listOf(800, 0, 0, 0) to "补充筹码", book.entries.last().let { it.deltas to it.note })
        assertEquals(book.totals, checkNotNull(guest.scores()).totals)
    }

    @Test fun aStandInComingBackDoesNotOpenTheOtherHands() {
        val r = room(TableGame.DOUDIZHU, 3)
        val guest = join(r, "小明")
        r.handle(null, Request.Ready(true)); r.handle(guest, Request.Ready(true))
        r.start()
        r.handle(guest, Request.Leave)
        val id = RoomIdentity.create()
        val standIn = join(r, "小红", watching = true, id = id)
        r.handle(standIn, Request.TakeOver(1))
        assertEquals(setOf(2), host.computers)
        r.disconnect(standIn)
        join(r, "小红", token = standIn.sent.filterIsInstance<Update.Roster>().last().token, id = id)
        val back = join(r, "小明", watching = true)         // still knows the hand 小红 plays now
        r.handle(back, Request.TakeOver(2))
        assertTrue(2 in host.computers)
        assertEquals(DealSession.PUBLIC, checkNotNull(DoudizhuViewCodec.decode(checkNotNull(back.lastView()).view)).viewer)
    }
}
