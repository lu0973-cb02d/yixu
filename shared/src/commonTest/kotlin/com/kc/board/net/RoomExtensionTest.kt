package com.kc.board.net

import com.kc.board.shared.deal.FoldReveal
import com.kc.board.shared.deal.doudizhu.BidMode
import com.kc.board.shared.deal.doudizhu.DoudizhuRules
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaRules
import com.kc.board.shared.table.GameRules
import com.kc.board.shared.table.TableGame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What 2.2.0 and 2.3.0 add to the wire without a new version of it. */
class RoomExtensionTest {
    @Test fun newCommandsTravel() {
        for (request in listOf(Request.Able(RoomLevel.NOW), Request.Say(13), Request.Report,
            Request.Ask(AskKind.DRAW), Request.Ask(AskKind.UNDO), Request.Reply(7, true), Request.Reply(Int.MAX_VALUE, false),
            Request.Change(TableGame.LUDO, 4, "q", false), Request.Change(TableGame.DOUDIZHU, 3, GameRules.standard(TableGame.DOUDIZHU), true)))
            assertEquals(request, RoomWire.request(RoomWire.encode(request)))
        assertNull(RoomWire.request(RoomWire.encode(Request.Report) + 0))
    }

    @Test fun olderVersionsTakeAnExtraForAPortraitOfNobody() {
        val extra = Update.Extra(Update.Extra.SAY, "2|1|小明")
        val bytes = RoomWire.encode(extra)
        assertEquals(extra, RoomWire.update(bytes))
        // Byte for byte the frame they know as a portrait, under a key they pass over: theirs start with "h".
        assertTrue(bytes.contentEquals(RoomWire.encode(Update.Avatar("x:say", "2|1|小明"))))
        val portrait = Update.Avatar("p3", "p3")
        assertEquals<Update?>(portrait, RoomWire.update(RoomWire.encode(portrait)))
    }

    @Test fun questionsTravelWithTheReasonsWhyNot() {
        val states = listOf(RoomAsks.NONE, RoomAsks(open = RoomAsk(3, AskKind.UNDO, 1)),
            RoomAsks(last = RoomAsk(12, AskKind.DRAW, 0), end = AskEnd.PLAYED_ON, mine = mapOf(AskKind.DRAW to AskBar.REFUSED, AskKind.UNDO to null))) +
            AskBar.entries.map { RoomAsks(mine = mapOf(AskKind.UNDO to it)) } + AskEnd.entries.map { RoomAsks(last = RoomAsk(1, AskKind.UNDO, 0), end = it) }
        for (state in states) assertEquals(state, RoomAsks.decode(state.encode()))
        // Something a later version may add at the end is passed over, and nonsense is nothing.
        assertEquals(states[2], RoomAsks.decode(states[2].encode() + "|5"))
        for (bad in listOf("", "1|9|0", "x", states[1].encode().replace("3|1|1", "3|1|2"))) assertNull(RoomAsks.decode(bad), bad)
        assertEquals(listOf(AskKind.UNDO, AskKind.DRAW), AskKind.at(TableGame.XIANGQI)); assertEquals(listOf(AskKind.UNDO), AskKind.at(TableGame.GOMOKU))
        for (game in TableGame.entries - TableGame.XIANGQI - TableGame.GOMOKU) assertTrue(AskKind.at(game).isEmpty(), "$game")
        // The numbers are what travels.
        assertEquals(listOf("DRAW", "UNDO"), AskKind.entries.map { it.name })
        assertEquals(listOf("AGREED", "REFUSED", "UNANSWERED", "WITHDRAWN", "PLAYED_ON"), AskEnd.entries.map { it.name })
        assertEquals(listOf("OPEN", "NOTHING", "OLD", "REFUSED", "AWAY"), AskBar.entries.map { it.name })
    }

    @Test fun onlyNewRulesNeedANewVersion() {
        for (game in TableGame.entries) assertEquals(if (game == TableGame.MAHJONG) 1 else 0, RoomLevel.of(game, GameRules.standard(game)), "$game")
        assertEquals(0, RoomLevel.of(TableGame.DOUDIZHU, DoudizhuRules(base = 5, bidMode = BidMode.GRAB).encode()))
        assertEquals(1, RoomLevel.of(TableGame.DOUDIZHU, DoudizhuRules(noShuffle = true).encode()))
        assertEquals(0, RoomLevel.of(TableGame.ZHAJINHUA, ZhajinhuaRules(foldReveal = FoldReveal.ON_FOLD).encode()))
        assertEquals(1, RoomLevel.of(TableGame.ZHAJINHUA, ZhajinhuaRules(bonus = 2).encode()))
        assertEquals(1, RoomLevel.of(TableGame.LUDO, "q"))
        assertEquals(1, RoomLevel.of(TableGame.LUDO, "f"))
    }

    @Test fun boardGamesTakeNoRulesButFlyingChessHasKinds() {
        for (rules in listOf("", "q", "f")) assertTrue(GameRules.valid(TableGame.LUDO, rules))
        for (rules in listOf("s", "Q", "qf", "x")) assertFalse(GameRules.valid(TableGame.LUDO, rules))
        assertTrue(GameRules.valid(TableGame.GOMOKU, "")); assertFalse(GameRules.valid(TableGame.GOMOKU, "q"))
        assertFalse(GameRules.valid(TableGame.HOLDEM, ""))
        assertTrue(GameRules.summary(TableGame.LUDO, "q").single().startsWith("快速局"))
    }

    @Test fun whatIsSaidKeepsItsNumbers() {
        assertEquals(Emote.all.indices.toList(), Emote.all.map { it.id })
        assertEquals("稳了", Emote.all[0].text); assertEquals("👍", Emote.all[8].text)
        assertEquals(8, Emote.all.count { !it.face }); assertEquals(6, Emote.all.count { it.face })
    }
}
