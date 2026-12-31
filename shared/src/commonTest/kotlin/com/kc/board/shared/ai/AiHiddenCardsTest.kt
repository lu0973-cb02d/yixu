package com.kc.board.shared.ai

import com.kc.board.shared.deal.Card
import com.kc.board.shared.deal.DealSession
import com.kc.board.shared.deal.blackjack.BlackjackMove
import com.kc.board.shared.deal.blackjack.BlackjackPhase
import com.kc.board.shared.deal.blackjack.BlackjackRules
import com.kc.board.shared.deal.blackjack.BlackjackTable
import com.kc.board.shared.deal.blackjack.BlackjackViewCodec
import com.kc.board.shared.deal.holdem.HoldemMove
import com.kc.board.shared.deal.holdem.HoldemRules
import com.kc.board.shared.deal.holdem.HoldemStreet
import com.kc.board.shared.deal.holdem.HoldemTable
import com.kc.board.shared.deal.holdem.HoldemViewCodec
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaMove
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaRules
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaTable
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaViewCodec
import com.kc.board.shared.table.TableGame
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiHiddenCardsTest {
    @Test fun holdemShowsOwnHandAndFlopWithoutRevealingOpponents() {
        val hands = cards("AS KH 6C 6D JS 9H").chunked(2)
        val otherHands = cards("2S 3H QS QD TS 8H").chunked(2)
        val flop = cards("4D 7C JC")
        fun dealToFlop(seatHands: List<List<Card>>): HoldemTable {
            val table = HoldemTable.withDeck(HoldemRules(), hands.size, orderedDeck(seatHands.flatten() + flop))
            repeat(hands.size) {
                val seat = table.waiting().single()
                val view = assertNotNull(HoldemViewCodec.decode(table.view(seat)))
                assertEquals(HoldemStreet.PREFLOP, view.street)
                val move = if (view.toCall > 0) HoldemMove.Call else HoldemMove.Check
                assertTrue(table.act(seat, move.encode()))
            }
            return table
        }

        val table = dealToFlop(hands)
        val viewer = table.waiting().single()
        val changedHands = hands.mapIndexed { seat, hand -> if (seat == viewer) hand else otherHands[seat] }
        val alternative = dealToFlop(changedHands)
        val view = assertNotNull(HoldemViewCodec.decode(table.view(viewer)))
        assertEquals(HoldemStreet.FLOP, view.street)
        assertEquals(flop, view.board)
        assertEquals(hands[viewer], view.seats[viewer].cards)
        for (opponent in hands.indices.filter { it != viewer }) {
            val opponentView = assertNotNull(HoldemViewCodec.decode(table.view(opponent)))
            assertEquals(hands[opponent], opponentView.seats[opponent].cards)
            assertNull(view.seats[opponent].cards)
            assertNull(view.seats[opponent].handName)
        }
        val hidden = (hands + changedHands).filter { it != hands[viewer] }.flatten()
        forMatchingQuestions(TableGame.HOLDEM, viewer, table, alternative) { assist, question ->
            assertCardVisibility(question, hands[viewer] + flop, hidden)
            assertMoves(question, HoldemMove.Check.encode())
            if (assist != AiAssist.NONE) assertTrue("当前牌型" in question.user)
        }
    }

    @Test fun zhajinhuaRevealsOnlyTheViewersHandAfterLooking() {
        val hands = cards("AS AH AD 8C 9C TC 2H 4D 6S").chunked(3)
        val otherHands = cards("3S 5H 7D KS KC QC JD JH JC").chunked(3)
        fun dealAfterOpponentLooks(seatHands: List<List<Card>>): Pair<ZhajinhuaTable, Int> {
            val table = ZhajinhuaTable.withDeck(ZhajinhuaRules(), hands.size, orderedDeck(seatHands.flatten()))
            val first = table.waiting().single()
            assertTrue(table.act(first, ZhajinhuaMove.Look.encode()))
            val firstView = assertNotNull(ZhajinhuaViewCodec.decode(table.view(first)))
            assertEquals(seatHands[first], firstView.seats[first].cards)
            assertTrue(table.act(first, ZhajinhuaMove.Call.encode()))
            return table to first
        }

        val (table, opponent) = dealAfterOpponentLooks(hands)
        val viewer = table.waiting().single()
        val (alternative, _) = dealAfterOpponentLooks(otherHands)
        val blind = assertNotNull(ZhajinhuaViewCodec.decode(table.view(viewer)))
        assertFalse(blind.seats[viewer].seen)
        assertTrue(blind.seats[opponent].seen)
        assertTrue(blind.seats.all { it.inHand && it.cards == null && it.handName == null })
        forMatchingQuestions(TableGame.ZHAJINHUA, viewer, table, alternative) { _, question ->
            assertCardVisibility(question, emptyList(), (hands + otherHands).flatten())
            assertTrue("你还没看牌" in question.user)
            assertFalse("你的牌力" in question.user)
            assertMoves(question, ZhajinhuaMove.Look.encode(), ZhajinhuaMove.Call.encode())
        }

        val changedHands = hands.mapIndexed { seat, hand -> if (seat == viewer) hand else otherHands[seat] }
        val (lookedAlternative, _) = dealAfterOpponentLooks(changedHands)
        for (game in listOf(table, lookedAlternative)) {
            assertTrue(game.act(viewer, ZhajinhuaMove.Look.encode()))
            assertEquals(viewer, game.waiting().single())
        }
        val looked = assertNotNull(ZhajinhuaViewCodec.decode(table.view(viewer)))
        assertTrue(looked.seats[viewer].seen)
        assertEquals(hands[viewer], looked.seats[viewer].cards)
        assertTrue(looked.seats.filter { it.seat != viewer }.all { it.cards == null && it.handName == null })
        val hidden = (hands + changedHands).filter { it != hands[viewer] }.flatten()
        forMatchingQuestions(TableGame.ZHAJINHUA, viewer, table, lookedAlternative) { assist, question ->
            assertCardVisibility(question, hands[viewer], hidden)
            assertMoves(question, ZhajinhuaMove.Call.encode(), ZhajinhuaMove.Fold.encode())
            assertTrue(question.options.none { it.move == ZhajinhuaMove.Look.encode() })
            assertEquals(assist != AiAssist.NONE, "你的牌力" in question.user)
        }
    }

    @Test fun blackjackKeepsTheHoleCardAndItsCountHiddenUntilSettlement() {
        val rules = BlackjackRules(decks = 1)
        val player = cards("5S 9H")
        val hiddenCards = cards("2C AC") // opposite Hi-Lo values, neither makes a natural blackjack with an ace up
        for (upCard in cards("7D AD")) {
            val (table, alternative) = hiddenCards.map { hole ->
                val shoe = orderedDeck(listOf(player[0], upCard, player[1], hole))
                BlackjackTable.withShoe(rules, 1, shoe).also {
                    assertTrue(it.act(0, BlackjackMove.Bet(rules.minBet).encode()))
                }
            }

            fun assertHiddenIn(phase: BlackjackPhase, vararg moves: BlackjackMove) {
                val view = assertNotNull(BlackjackViewCodec.decode(table.view(0)))
                assertEquals(phase, view.phase)
                assertEquals(listOf(upCard, null), view.dealer)
                assertEquals(player, view.seats.single().hands.single().cards)
                val expectedCount = if (upCard.rank == 14) 0 else 1
                assertEquals(expectedCount, view.runningCount)
                forMatchingQuestions(TableGame.BLACKJACK, 0, table, alternative) { assist, question ->
                    assertCardVisibility(question, player + upCard, hiddenCards)
                    assertTrue("暗牌" in question.user)
                    assertMoves(question, *moves.map { it.encode() }.toTypedArray())
                    assertEquals(assist != AiAssist.NONE, "Hi-Lo" in question.user)
                }
            }

            val decline = BlackjackMove.Insurance(false)
            if (upCard.rank == 14) {
                assertHiddenIn(BlackjackPhase.INSURANCE, BlackjackMove.Insurance(true), decline)
                for (game in listOf(table, alternative)) assertTrue(game.act(0, decline.encode()))
            }
            assertHiddenIn(BlackjackPhase.PLAYING, BlackjackMove.Hit, BlackjackMove.Stand)

            for ((game, hole) in listOf(table, alternative).zip(hiddenCards)) {
                assertTrue(game.act(0, BlackjackMove.Stand.encode()))
                val settled = assertNotNull(BlackjackViewCodec.decode(game.view(0)))
                assertEquals(BlackjackPhase.SETTLED, settled.phase)
                assertEquals(hole, settled.dealer[1])
                for (assist in AiAssist.entries) {
                    val question = assertNotNull(DealQuestion.build(TableGame.BLACKJACK, game.view(0), assist, Random(7)))
                    assertCardVisibility(question, player + listOf(upCard, hole), emptyList())
                    assertFalse("暗牌" in question.user)
                    assertEquals(listOf(BlackjackMove.Next.encode()), question.options.map { it.move })
                }
            }
        }
    }

    /** Changing cards the seat cannot see must leave every field, including engine recommendations, identical. */
    private fun forMatchingQuestions(
        game: TableGame,
        viewer: Int,
        table: DealSession,
        alternative: DealSession,
        verify: (AiAssist, AiQuestion) -> Unit,
    ) {
        assertEquals(viewer, alternative.waiting().single())
        val view = table.view(viewer)
        val alternateView = alternative.view(viewer)
        assertEquals(view, alternateView, "$game serialized seat view depends on hidden cards")
        for (assist in AiAssist.entries) {
            val original = assertNotNull(DealQuestion.build(game, view, assist, Random(7)), "$game / $assist")
            val changed = assertNotNull(DealQuestion.build(game, alternateView, assist, Random(7)), "$game / $assist")
            assertEquals(original.system, changed.system, "$game / $assist system")
            assertEquals(original.user, changed.user, "$game / $assist user")
            assertEquals(original.options, changed.options, "$game / $assist options")
            assertEquals(if (assist == AiAssist.ENGINE) 1 else 0, original.options.count { "【内置电脑建议】" in it.label })
            verify(assist, original)
        }
    }

    private fun assertCardVisibility(question: AiQuestion, visible: List<Card>, hidden: List<Card>) {
        val fields = buildList {
            add("system" to question.system)
            add("user" to question.user)
            for ((index, option) in question.options.withIndex()) {
                add("options[$index].move" to option.move)
                add("options[$index].label" to option.label)
            }
        }
        for (card in visible) {
            val face = "${card.label}${assertNotNull(card.suit).symbol}"
            assertTrue(face in question.user, "Missing visible card $face")
        }
        for (card in hidden) {
            val face = "${card.label}${assertNotNull(card.suit).symbol}"
            for ((name, value) in fields) assertFalse(face in value, "$name revealed hidden card $face")
        }
    }

    private fun assertMoves(question: AiQuestion, vararg required: String) {
        val offered = question.options.map { it.move }
        assertTrue(offered.size > 1 && offered.containsAll(required.toList()), "Expected ${required.toList()} in $offered")
    }

    private fun cards(codes: String): List<Card> = codes.split(' ').map { assertNotNull(Card.decode(it), it) }

    private fun orderedDeck(first: List<Card>): List<Card> {
        assertEquals(first.size, first.toSet().size)
        return first + Card.deck().filterNot { it in first }
    }
}
