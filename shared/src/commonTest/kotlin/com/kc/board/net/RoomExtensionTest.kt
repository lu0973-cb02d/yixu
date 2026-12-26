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

/** What 2.2.0 adds to the wire without a new version of it. */
class RoomExtensionTest {
    @Test fun newCommandsTravel() {
        for (request in listOf(Request.Able(RoomLevel.NOW), Request.Say(13), Request.Report,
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
