package com.kc.board.net

import com.kc.board.shared.deal.doudizhu.DoudizhuComputer
import com.kc.board.shared.deal.doudizhu.DoudizhuPhase
import com.kc.board.shared.deal.doudizhu.DoudizhuRules
import com.kc.board.shared.deal.doudizhu.DoudizhuViewCodec
import com.kc.board.shared.games.ludo.LudoMode
import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.score.EveningReport
import com.kc.board.shared.score.ScoreBook
import com.kc.board.shared.games.ludo.LudoEngine
import com.kc.board.shared.games.ludo.LudoTurnPhase
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import com.kc.board.shared.table.TableSession
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An evening in one room: other games without a new room, scores that go with the people, taking turns to begin, saying things. */
class RoomEveningTest {
    private val instance = "0135789abcdef0"
    private var clock = 9_000_000L
    private val queued = mutableListOf<Pair<Long, () -> Unit>>()

    /** A device keeps its [identity] for a room and brings it again; an account ([account]) is known to the server alone. */
    private class Guest(val name: String, val identity: RoomIdentity = RoomIdentity.create(), val account: String = "") : FlushingLink {
        val sent = mutableListOf<Update>()
        var token = ""
        override fun send(bytes: ByteArray) { sent += checkNotNull(RoomWire.update(bytes)) { "undecodable frame" } }
        override fun close() {}
        override fun closeAfterFlush() {}
        val room get() = sent.filterIsInstance<Update.Roster>().last().state
        val seat get() = room.mySeat
        fun errors() = sent.filterIsInstance<Update.Error>().map { it.reason }
        fun closed() = sent.filterIsInstance<Update.Closed>().lastOrNull()?.reason
        fun scores() = checkNotNull(sent.filterIsInstance<Update.Scores>().lastOrNull()?.let { ScoreBook.decode(it.encoded) })
        fun table() = checkNotNull(sent.filterIsInstance<Update.Snapshot>().lastOrNull()?.let { TableSession.decode(it.encoded) })
        /** Moves made: those of the last snapshot and the steps told since. */
        fun revision() = table().revision + sent.drop(sent.indexOfLast { it is Update.Snapshot }).count { it is Update.Step }
        fun sayings() = sent.filterIsInstance<Update.Extra>().filter { it.kind == Update.Extra.SAY }.map { checkNotNull(Saying.of(it)) }
    }

    /** As the server opens it: whoever comes first is the moderator. */
    private fun room(game: TableGame, seats: Int, rules: String = "", fill: Boolean = false) =
        RoomAuthority("1234", game, seats, "服务器", watching = true, now = { clock }, die = { dice }, instance = instance, rules = rules, fillComputers = fill,
            random = Random(5), post = { delay, block -> queued += (clock + delay) to block }, onHost = {}).also { it.detachHost() }

    /** [level] 0 is a device on 2.1.3, which passes the greeting over and says nothing of itself. */
    private fun RoomAuthority.come(guest: Guest, level: Int = RoomLevel.NOW, watching: Boolean = false): Guest {
        issueChallenge(guest)
        val hello = guest.sent.last { it is Update.Extra } as Update.Extra
        assertEquals(Update.Extra.HELLO, hello.kind)
        if (level > 0) able(guest, level)
        val c = guest.sent.filterIsInstance<Update.Challenge>().last()
        connect(guest, Request.Join("1234", guest.name, guest.token, watching, "p0", instance, guest.identity.publicKey,
            guest.identity.sign("1234", c.instance, c.nonce, guest.token)), guest.account)
        guest.sent.filterIsInstance<Update.Roster>().lastOrNull()?.let { guest.token = it.token }
        return guest
    }

    private fun RoomAuthority.start(vararg players: Guest) {
        players.forEach { handle(it, Request.Ready(true)) }
        handle(players.first { it.room.isHost }, Request.Start)
    }

    private var dice = 6

    /** Plays 飞行棋 to its end, which nobody can bring about by giving up: the others throw nothing but ones. */
    private fun RoomAuthority.flyHome(winner: Guest, vararg others: Guest) {
        val game = winner.table(); val luck = Random(3); val engine = LudoEngine(checkNotNull(game.ludo).rules)
        repeat(9000) {
            if (game.finished) { assertEquals(winner.seat, game.winnerSeat); return }
            val who = (listOf(winner) + others).first { it.seat == game.turnSeat }; val now = checkNotNull(game.ludo)
            val action = if (now.phase == LudoTurnPhase.NEED_ROLL) { dice = if (who === winner) luck.nextInt(1, 7) else 1; TableAction.Roll(dice) }
                else TableAction.Fly(engine.legalMoves(now).last())
            handle(who, Request.Play(matchId, game.revision, action.takeIf { it is TableAction.Fly }))
            assertTrue(game.apply(action, who.seat))
        }
        error("nobody came home")
    }

    private fun RoomAuthority.resign(who: Guest) = handle(who, Request.Play(matchId, who.revision(), TableAction.Resign))

    private fun drain(limit: Int = 400) {
        var n = 0
        while (queued.isNotEmpty() && n++ < limit) {
            val next = queued.minBy { it.first }
            queued.remove(next); clock = maxOf(clock, next.first); next.second()
        }
    }

    // ---- versions ----

    @Test fun olderDevicesPlayAsBeforeAndAreToldWhyTheyCannotJoinWhatIsNew() {
        val r = room(TableGame.LUDO, 2)
        val a = r.come(Guest("小明")); val old = r.come(Guest("旧版"), level = 0)
        r.start(a, old)
        assertEquals(RoomPhase.PLAYING, old.room.phase)
        assertTrue(old.table().encode().startsWith("KB3|LUDO|2"))
        val quick = room(TableGame.LUDO, 2, rules = "q")
        assertNull(quick.come(Guest("小明")).closed())
        assertEquals(RoomLevel.TOO_OLD, quick.come(Guest("旧版"), level = 0).closed())
        assertEquals(1, quick.come(Guest("小红")).room.mySeat)
    }

    @Test fun someoneOnAnOlderVersionHoldsUpOnlyWhatTheyCannotPlay() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明")); val old = r.come(Guest("旧版"), level = 0)
        r.handle(a, Request.Change(TableGame.LUDO, 2, "q", false))
        assertTrue(a.errors().last().startsWith("旧版 的弈叙还是旧版本"))
        assertEquals(TableGame.GOMOKU, old.room.game)
        r.handle(a, Request.Change(TableGame.LUDO, 2, "", false))
        assertEquals(TableGame.LUDO, old.room.game)
    }

    // ---- another game in the same room ----

    @Test fun theModeratorChangesTheGameAndEverybodyStays() {
        val r = room(TableGame.LUDO, 4)
        val people = listOf("小明", "小红", "阿强", "小丽").map { r.come(Guest(it)) }
        val watcher = r.come(Guest("观众"), watching = true)
        val a = people[0]; val d = people[3]
        // The moderator, who sits last, keeps a seat at a board for two; the others wait their turn.
        r.handle(a, Request.Swap(3)); r.handle(d, Request.Answer(true))
        assertEquals(3, a.seat)
        r.handle(people[1], Request.Change(TableGame.GOMOKU, 2, "", false))
        assertEquals("只有房主可以换游戏", people[1].errors().last())
        r.handle(a, Request.Change(TableGame.GOMOKU, 2, "", false))
        for (g in people + watcher) {
            assertEquals(TableGame.GOMOKU, g.room.game); assertEquals(2, g.room.seats)
            assertEquals(RoomPhase.LOBBY, g.room.phase); assertEquals("1234", g.room.roomCode)
            assertEquals(listOf("小丽", "小明"), g.room.members.sortedBy { it.seat }.map { it.name })
            assertTrue(g.room.members.none { it.ready })
        }
        assertEquals(listOf("小红", "阿强"), a.room.watchers.filter { it.queued }.map { it.name })
        // Back to four seats: those who were waiting sit down again, the watcher goes on watching.
        r.handle(a, Request.Change(TableGame.DOUDIZHU, 3, DoudizhuRules(base = 5).encode(), true))
        assertEquals(listOf("小丽", "小明", "小红"), a.room.members.sortedBy { it.seat }.map { it.name })
        assertTrue(a.room.fillComputers); assertEquals(DoudizhuRules(base = 5).encode(), a.room.rules)
        r.handle(a, Request.Change(TableGame.LUDO, 4, "f", true))
        assertEquals(listOf("小丽", "小明", "小红", "阿强"), a.room.members.sortedBy { it.seat }.map { it.name })
        assertFalse("a board game has no computer seats in rooms", a.room.fillComputers)
        r.start(*people.sortedBy { it.seat }.toTypedArray())
        assertEquals(LudoMode.FLASH, watcher.table().mode)
    }

    @Test fun nothingChangesWhileAGameIsOnOrForNonsense() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红"))
        for (bad in listOf(Request.Change(TableGame.GOMOKU, 3, "", false), Request.Change(TableGame.LUDO, 4, "zz", false),
            Request.Change(TableGame.HOLDEM, 4, "", true), Request.Change(TableGame.BLACKJACK, 1, "", true))) {
            r.handle(a, bad)
            assertEquals("房间规则无效", a.errors().last()); assertEquals(TableGame.GOMOKU, a.room.game)
        }
        r.start(a, b)
        r.handle(a, Request.Change(TableGame.LUDO, 2, "", false))
        assertTrue(a.errors().last().contains("还没结束")); assertEquals(TableGame.GOMOKU, b.room.game)
        r.resign(b)
        // From the finished board straight to another game, without the way over the waiting room.
        r.handle(a, Request.Change(TableGame.XIANGQI, 2, "", false))
        assertEquals(TableGame.XIANGQI to RoomPhase.LOBBY, b.room.let { it.game to it.phase })
    }

    @Test fun everyGameOfTheEveningKeepsItsOwnScores() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红"))
        r.start(a, b); r.resign(b)
        assertEquals(1, a.scores().totals[a.seat])
        r.handle(a, Request.Change(TableGame.LUDO, 3, "q", false))
        assertEquals(listOf(0, 0, 0), a.scores().totals)
        val c = r.come(Guest("阿强"))
        r.start(a, b, c); r.flyHome(b, a, c)
        assertEquals(listOf(-1, 2, -1), listOf(a, b, c).map { a.scores().totals[it.seat] })
        r.handle(a, Request.Change(TableGame.GOMOKU, 2, "", false))
        assertEquals(1, b.scores().totals[a.seat]); assertEquals(1, b.scores().rounds)
        r.handle(b, Request.Report)
        val report = checkNotNull(EveningReport.decode(b.sent.filterIsInstance<Update.Extra>().last { it.kind == Update.Extra.REPORT }.data))
        assertEquals(listOf("五子棋 1 局：小明 1 胜", "飞行棋 1 局：小红 1 胜"), report.games)
    }

    // ---- scores go with the people ----

    @Test fun scoresFollowPeopleWhoChangeSeatsLeaveAndComeBack() {
        val r = room(TableGame.XIANGQI, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红")); val c = r.come(Guest("阿强"), watching = true)
        r.start(a, b); r.resign(b)
        r.handle(a, Request.NextRound)
        r.handle(a, Request.Swap(b.seat)); r.handle(b, Request.Answer(true))
        // Told at once, before anything else is played.
        assertEquals(listOf("小红" to -1, "小明" to 1), c.scores().let { s -> s.names.zip(s.totals) })
        r.handle(b, Request.Watch); r.handle(c, Request.Claim)
        assertEquals(listOf("阿强" to 0, "小明" to 1), c.scores().let { s -> s.names.zip(s.totals) })
        // Gone for good and back under a new token, and a new name: the same person.
        r.handle(a, Request.Leave)
        val again = r.come(Guest("明哥", a.identity))
        assertEquals(1, again.scores().let { it.totals[it.names.indexOf("明哥")] })
        // The app closed without a word, and its owner is back before the seat is given away.
        r.disconnect(again)
        val third = r.come(Guest("明哥", a.identity), watching = true)
        r.handle(third, Request.Watch); clock += RoomAuthority.GRACE + 1; r.tick()
        r.handle(third, Request.Claim)
        assertEquals(1, third.scores().totals[third.seat])
    }

    /** Closed by the system more than once, and back under a new token each time before the seat is given away. */
    @Test fun whoeverComesBackTwiceKeepsTheirScore() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红"))
        r.start(a, b); r.resign(b); r.handle(a, Request.NextRound)
        var back = a
        repeat(3) { r.disconnect(back); back = r.come(Guest("小明", a.identity), watching = true) }
        clock += RoomAuthority.GRACE + 1; r.tick(); r.handle(back, Request.Claim)
        assertEquals("小明" to 1, back.scores().let { it.names[back.seat] to it.totals[back.seat] })
    }

    @Test fun namesakesKeepTheirScoresApart() {
        for (accounts in listOf(false, true)) {
            val r = room(TableGame.GOMOKU, 2)
            val a = r.come(Guest(PlayerNickname.DEFAULT, account = if (accounts) "u1" else "")); val b = r.come(Guest("小红"))
            r.start(a, b); r.resign(b)
            // The connection of the one breaks, and another of the same name comes to watch.
            r.disconnect(a)
            val c = r.come(Guest(PlayerNickname.DEFAULT, account = if (accounts) "u2" else ""), watching = true)
            val back = Guest(PlayerNickname.DEFAULT, a.identity, a.account).also { it.token = a.token }
            r.come(back)
            assertEquals(1, back.scores().totals[back.seat])
            // Gone altogether: whoever else is called so still begins with nothing, on any version.
            r.handle(listOf(back, b).first { it.room.isHost }, Request.NextRound); r.handle(back, Request.Leave)
            r.handle(c, Request.Claim)
            assertEquals(0, c.scores().totals[c.seat])
            r.handle(c, Request.Watch)
            val old = r.come(Guest(PlayerNickname.DEFAULT), level = 0)
            assertEquals(0, old.scores().totals[old.seat])
            r.handle(old, Request.Leave)
            // The same account on another device is still that person; so is the same device.
            val home = r.come(if (accounts) Guest("老王", account = "u1") else Guest("老王", a.identity))
            assertEquals(1, home.scores().totals[home.seat])
        }
    }

    @Test fun anOlderVersionIsStillKnownByANameOfItsOwn() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明"), level = 0); val b = r.come(Guest("小红"))
        r.start(a, b); r.resign(b); r.handle(a, Request.NextRound); r.handle(a, Request.Leave)
        assertEquals(1, r.come(Guest("小明"), level = 0).let { it.scores().totals[it.seat] })
    }

    @Test fun aSeatNobodyHasHadCannotBeGivenPoints() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明"))
        r.handle(a, Request.Adjust(1, 5, "")); r.handle(a, Request.Adjust(0, 3, "让三子"))
        assertEquals(listOf("这个座位还没有人坐过，坐下后再调整"), a.errors())
        assertEquals(listOf(3, 0), a.scores().totals)
    }

    @Test fun chipsWonByAComputerAreNotThoseOfWhoTakesItsSeat() {
        val r = room(TableGame.DOUDIZHU, 3, rules = DoudizhuRules().encode(), fill = true)
        val a = r.come(Guest("小明"))
        r.start(a)
        repeat(60) { if (a.scores().rounds < 2) playDoudizhu(r, a) }
        val before = a.scores()
        assertTrue(before.rounds >= 2)
        val b = r.come(Guest("小红"), watching = true)
        r.handle(b, Request.TakeOver(1))
        assertEquals(1, b.seat)
        assertEquals(0, a.scores().totals[1]); assertEquals("小红", a.scores().names[1])
        assertEquals(before.totals[0], a.scores().totals[0])
        r.handle(b, Request.Leave)
        assertEquals(before.totals[1], a.scores().totals[1])
    }

    /** Lets the computers move, then plays for [g] what a computer would. */
    private fun playDoudizhu(r: RoomAuthority, g: Guest) {
        drain(60)
        val deal = g.sent.filterIsInstance<Update.Deal>().last()
        val move = DoudizhuComputer.decide(checkNotNull(DoudizhuViewCodec.decode(deal.view)), 1, Random(clock)) ?: return
        r.handle(g, Request.Act(deal.match, deal.revision, move.encode()))
    }

    // ---- who begins ----

    @Test fun whoeverBeganLetsTheOtherBeginTheNextGame() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红"))
        val began = mutableListOf<String>()
        repeat(4) { r.start(a, b); began += if (a.seat == 0) "小明" else "小红"; r.resign(if (it == 2) a else b) }
        assertEquals(listOf("小明", "小红", "小明", "小红"), began)
        assertEquals(listOf(2, -2), listOf(a, b).map { a.scores().totals[it.seat] })
        // They have changed seats themselves: that is their wish, and not undone.
        r.handle(a, Request.NextRound); val first = if (a.seat == 1) a else b
        r.handle(first, Request.Swap(0)); r.handle(if (first === a) b else a, Request.Answer(true))
        assertEquals(0, first.seat)
        r.start(a, b)
        assertEquals(0, first.seat)
        r.resign(b)
        // Somebody new takes the place of the one who would begin: whoever began last time still does not.
        r.handle(a, Request.NextRound)
        val second = if (a.seat == 1) a else b; val stays = if (second === a) b else a
        r.handle(second, Request.Leave); val c = r.come(Guest("阿强"))
        r.start(*(listOf(stays, c).toTypedArray()))
        assertEquals(1 to 0, stays.seat to c.seat)
    }

    @Test fun atFlyingChessTheNextSeatThrowsFirst() {
        val r = room(TableGame.LUDO, 3)
        val people = listOf("小明", "小红", "阿强").map { r.come(Guest(it)) }
        val firsts = List(4) {
            r.start(*people.toTypedArray())
            people[1].table().first.also { r.flyHome(people[1], people[0], people[2]) }
        }
        assertEquals(listOf(0, 1, 2, 0), firsts)
        // Somebody on an older version watches: such games always begin with the first seat, and the next one too.
        val old = r.come(Guest("旧版"), level = 0, watching = true)
        assertNull(old.closed())
        r.start(*people.toTypedArray())
        assertTrue(old.table().encode().startsWith("KB3|"))
        r.flyHome(people[1], people[0], people[2])
        r.handle(old, Request.Leave)
        r.start(*people.toTypedArray())
        assertEquals(1, people[0].table().first)
        // What the table plays now is more than an older version can read.
        assertEquals(RoomLevel.TOO_OLD, r.come(Guest("旧版"), level = 0, watching = true).closed())
    }

    /** The button is gone, but versions before 2.3.0 still have it. */
    @Test fun nobodyGivesUpAtFlyingChess() {
        val r = room(TableGame.LUDO, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红"))
        r.start(a, b); r.resign(b)
        assertTrue(b.errors().last().contains("不能认输")); assertEquals(0, a.revision())
        r.handle(a, Request.Play(r.matchId, 0, null)); assertEquals(1, b.revision())
    }

    @Test fun theFinishedBoardSaysWhoBeginsTheNextGame() {
        val r = room(TableGame.XIANGQI, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红"))
        r.start(a, b); r.resign(a)
        // As a client puts it together: the roster, what the room can do, and the board.
        fun RoomState.at(guest: Guest) = copy(table = guest.table().also { it.apply(TableAction.Resign, 0) }, level = RoomLevel.NOW)
        assertEquals("下一局由小红先走", checkNotNull(a.room.at(a).rematch()).detail)
        assertNull("a room on an older version keeps the seats", checkNotNull(a.room.at(a).copy(level = 0).rematch()).detail)
        r.start(a, b)
        assertEquals(1 to 0, a.seat to b.seat)
    }

    // ---- a sitting ended while a computer was about to move ----

    @Test fun computersPlayOnInASittingThatFollowsAnEndedOne() {
        val r = room(TableGame.DOUDIZHU, 3, rules = DoudizhuRules().encode(), fill = true)
        val a = r.come(Guest("小明"))
        fun settled() = DoudizhuViewCodec.decode(a.sent.filterIsInstance<Update.Deal>().last().view)!!.phase == DoudizhuPhase.SETTLED
        repeat(3) { sitting ->
            r.start(a)
            var steps = 0
            while (!settled()) {
                playDoudizhu(r, a)
                assertTrue("sitting $sitting stands still", ++steps < 400)
            }
            // The computers are about to get ready for the next hand; the moderator ends the sitting first.
            r.handle(a, Request.NextRound)
            assertEquals(RoomPhase.LOBBY, a.room.phase)
        }
    }

    // ---- saying things ----

    @Test fun whatSomebodySaysReachesEverybodyButNotTooOften() {
        val r = room(TableGame.GOMOKU, 2)
        val a = r.come(Guest("小明")); val b = r.come(Guest("小红")); val w = r.come(Guest("观众"), watching = true)
        val old = r.come(Guest("旧版"), level = 0, watching = true)
        r.handle(b, Request.Say(1)); r.handle(b, Request.Say(2))
        for (g in listOf(a, b, w)) assertEquals(listOf(Saying(1, Emote.all[1], "小红")), g.sayings())
        clock += Emote.PAUSE
        r.handle(b, Request.Say(99)); r.handle(w, Request.Say(8)); r.handle(b, Request.Say(2))
        assertEquals(listOf(Saying(1, Emote.all[1], "小红"), Saying(-1, Emote.all[8], "观众"), Saying(1, Emote.all[2], "小红")), a.sayings())
        // It travels as a portrait that nobody has, so an older version is not disturbed.
        assertTrue(old.sent.filterIsInstance<Update.Extra>().all { RoomWire.encode(it)[3].toInt() == 25 })
    }

    // ---- stickers of one's own ----

    /** A small GIF, a different one for every [n]; with a note in it, which readers pass over, that is longer than one message when [large]. */
    private fun picture(n: Int, large: Boolean = false): ByteArray {
        val r = Random(n); val out = ArrayList<Byte>()
        fun put(vararg bytes: Int) = bytes.forEach { out += it.toByte() }
        "GIF89a".forEach { put(it.code) }; put(20, 0, 20, 0, 0x80, 0, 0); repeat(6) { put(r.nextInt(256)) }
        put(0x21, 0xFE); repeat(if (large) 500 else 1) { put(255); repeat(255) { put(r.nextInt(256)) } }; put(0)
        put(0x2C, 0, 0, 0, 0, 20, 0, 20, 0, 0, 2, 2, 0x44, 0x01, 0, 0x3B)
        return out.toByteArray().also { assertNotNull(Stickers.look(it)) }
    }
    private fun Guest.shown() = sent.filterIsInstance<Update.Extra>().filter { it.kind == Update.Extra.SHOW }.map { checkNotNull(Saying.of(it)) }

    @Test fun theServerShowsOnlyWhatIsInOnesOwnCollection() {
        val key = Stickers.key(picture(1)); val asked = mutableListOf<Pair<String, String>>()
        val r = RoomAuthority("1234", TableGame.GOMOKU, 2, "服务器", watching = true, now = { clock }, instance = instance, pictures = object : RoomPictures {
            override fun mayShow(account: String, key: String): Boolean { asked += account to key; return account == "u1" }
        }, onHost = {}).also { it.detachHost() }
        val a = r.come(Guest("小明", account = "u1")); val b = r.come(Guest("小红", account = "u2")); val old = r.come(Guest("旧版"), level = 1, watching = true)
        r.handle(a, Request.Show(key)); r.handle(a, Request.Show(key))
        for (g in listOf(a, b)) assertEquals(listOf(Saying(0, null, "小明", key)), g.shown())
        r.handle(b, Request.Show(key))
        assertEquals("这张表情已经不在你的表情包里了", b.errors().single()); assertEquals(1, a.shown().size)
        assertEquals(listOf("u1" to key, "u2" to key), asked)
        // The pictures themselves come from the server, not through the room.
        r.handle(b, Request.Fetch(key)); r.handle(a, Request.Give(Piece.cut(key, picture(1)).first()))
        assertTrue(b.sent.none { it is Update.Part })
        assertTrue("an older version passes it over", old.sent.filterIsInstance<Update.Extra>().all { RoomWire.encode(it)[3].toInt() == 25 })
        // It is something said: the same pause for both.
        clock += Emote.PAUSE - 1; r.handle(a, Request.Say(1)); assertTrue(a.sayings().isEmpty())
        clock += 1; r.handle(a, Request.Say(1)); r.handle(a, Request.Show(key)); assertEquals(1, a.sayings().size); assertEquals(1, a.shown().size)
    }

    @Test fun aRoomOnAPhoneHandsPicturesOn() {
        val here = mutableMapOf<String, ByteArray>(); val heard = mutableListOf<Update.Extra>()
        val r = RoomAuthority("1234", TableGame.GOMOKU, 2, "房主", now = { clock }, instance = instance, pictures = object : RoomPictures {
            override val passedOn get() = true
            override fun mayShow(account: String, key: String) = key in here
            override fun give(key: String) = here[key]
            override fun take(key: String, picture: ByteArray) { here[key] = picture }
        }, onHost = {})
        r.onExtra = { heard += it }
        val b = r.come(Guest("小红")); val c = r.come(Guest("观众"), watching = true)
        val large = picture(2, large = true); val key = Stickers.key(large)
        assertTrue(large.size > 100_000)
        // The room does not know it yet, so it asks for it before anybody is told.
        r.handle(b, Request.Show(key))
        assertEquals(Update.Extra(Update.Extra.SEND, key), b.sent.last()); assertTrue(c.shown().isEmpty())
        for (piece in Piece.cut(key, large)) {
            val bytes = RoomWire.encode(Request.Give(piece))
            assertTrue("a phone takes messages of 16 KB", bytes.size <= 16 * 1024)
            r.handle(b, checkNotNull(RoomWire.request(bytes)))
        }
        assertEquals(listOf(Saying(1, null, "小红", key)), c.shown()); assertEquals(c.shown(), b.shown()); assertEquals(c.shown().single(), Saying.of(heard.last()))
        r.handle(c, Request.Fetch(key))
        val got = PicturePieces(key); c.sent.filterIsInstance<Update.Part>().forEach { got.add(it.piece) }
        assertTrue(large.contentEquals(got.picture))
        // Known now: shown at once, by the phone's owner as well.
        clock += Emote.PAUSE; r.handle(c, Request.Show(key)); r.handle(null, Request.Show(key))
        assertEquals(listOf(1, -1, 0), c.shown().map { it.seat })
        // Another picture than announced, or nonsense, is not shown to anybody.
        clock += Emote.PAUSE; val other = Stickers.key(picture(3)); r.handle(b, Request.Show(other))
        Piece.cut(other, picture(4)).forEach { r.handle(b, Request.Give(it)) }
        assertEquals(3, c.shown().size); assertFalse(other in here)
        // A room that cannot hand them on says so, once somebody tries.
        val ble = RoomAuthority("1234", TableGame.GOMOKU, 2, "房主", now = { clock }, instance = instance, onHost = {})
        val d = ble.come(Guest("小刚")); ble.handle(d, Request.Show(key))
        assertEquals("这个房间发不了自己的表情", d.errors().single())
    }

    @Test fun aRoomOnAPhoneSaysTheSameToItsOwner() {
        var state = RoomState(); val heard = mutableListOf<Update.Extra>()
        val r = RoomAuthority("1234", TableGame.GOMOKU, 2, "房主", now = { clock }, instance = instance, onHost = { state = it })
        r.onExtra = { heard += it }
        val b = r.come(Guest("小红"))
        assertEquals(RoomLevel.NOW, state.level)
        r.handle(null, Request.Say(0)); r.handle(b, Request.Say(3))
        assertEquals(listOf(0 to "房主", 1 to "小红"), heard.map { checkNotNull(Saying.of(it)).let { s -> s.seat to s.name } })
        assertEquals(heard.size, b.sayings().size)
        r.handle(null, Request.Report)
        assertNull(EveningReport.decode(heard.last().data))
        r.handle(null, Request.Ready(true)); r.handle(b, Request.Ready(true)); r.handle(null, Request.Start)
        r.handle(b, Request.Play(1, 0, TableAction.Resign))
        r.handle(null, Request.Report)
        assertEquals(listOf("五子棋 1 局：房主 1 胜"), assertNotNullReport(heard.last()).games)
        assertEquals(1, checkNotNull(state.scores).totals[0])
    }

    private fun assertNotNullReport(extra: Update.Extra): EveningReport {
        assertEquals(Update.Extra.REPORT, extra.kind)
        val report = EveningReport.decode(extra.data)
        assertNotNull(report)
        return report!!
    }
}
