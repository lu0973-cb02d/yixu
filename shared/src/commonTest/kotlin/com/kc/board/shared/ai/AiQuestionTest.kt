package com.kc.board.shared.ai

import com.kc.board.shared.deal.DealGames
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaRules
import com.kc.board.shared.games.chess.*
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import com.kc.board.shared.table.TableSession
import kotlin.random.Random
import kotlin.test.*

class AiQuestionTest {
    // ---------------------------------------------------------------- replies

    @Test fun readsPlainJson() {
        val p = assertNotNull(AiReply.parse("{\"choice\": 3, \"say\": \"看我的\"}", 5))
        assertEquals(2, p.index); assertEquals("看我的", p.say)
    }

    @Test fun readsFencedJsonAfterReasoning() {
        val text = "<think>车吃马不错，但 choice 7 也行</think>\n```json\n{\"choice\":\"4\",\"say\":\"\"}\n```"
        val p = assertNotNull(AiReply.parse(text, 9))
        assertEquals(3, p.index); assertNull(p.say)
    }

    @Test fun readsALoneNumber() {
        assertEquals(1, AiReply.parse("选 2", 3)?.index)
        assertEquals(0, AiReply.parse("1", 3)?.index)
    }

    @Test fun rejectsOutOfRangeOrMissing() {
        assertNull(AiReply.parse("{\"choice\": 9}", 3))
        assertNull(AiReply.parse("我觉得应该进攻，比较 3 和 5 之后选择 5", 9))
        assertNull(AiReply.parse("", 3))
    }

    /** A thinking model writes pages before it answers, and some go on talking. */
    @Test fun readsPastPagesOfThoughts() {
        val thoughts = "<think>" + "先看对手的炮，choice: 3 好像也行。\n".repeat(20_000) + "</think>"
        for (letters in listOf(1, 3_000, 200_000)) {
            val p = assertNotNull(AiReply.parse(thoughts + "{\"choice\": 2, \"say\": \"" + "好".repeat(letters) + "\"}", 3))
            assertEquals(1, p.index); assertEquals("好".repeat(minOf(letters, AiReply.MAX_SAY)), p.say)
        }
    }

    @Test fun leavesOutOnlyClosedThoughts() {
        assertEquals(1, AiReply.parse("<think>choice: 3</think>choice: 2", 5)?.index)
        assertEquals(1, AiReply.parse("<think>a</think> 嗯 <think>choice: 3</think> {\"choice\": 2}", 5)?.index)
        assertEquals(2, AiReply.parse("<think>choice: 3", 5)?.index)
    }

    @Test fun remarksEndAtTheirOwnQuote() {
        fun said(text: String) = assertNotNull(AiReply.parse("{\"choice\": 1, \"say\" : $text", 3)).say
        assertEquals("他说\"好\"", said("\"他说\\\"好\\\"\"}"))
        assertEquals("a\\b", said("\"a\\\\b\"}"))
        assertNull(said("\"\"}"))
        // Cut off in the middle by a limit on the answer's length.
        assertNull(said("\"没说完")); assertNull(said("\"没说完\\"))
    }

    @Test fun exchangeRetriesOnceThenGivesUp() {
        val q = AiQuestion("s", "u", listOf(AiOption("a", "A"), AiOption("b", "B")))
        val x = AiExchange(q)
        assertEquals(2, x.start().size)
        val again = assertIs<AiExchange.Step.Ask>(x.reply("嗯……"))
        assertEquals(4, again.messages.size)
        assertIs<AiExchange.Step.GiveUp>(x.reply("还是不知道"))
    }

    @Test fun exchangeRetriesAFailedCallOnce() {
        val q = AiQuestion("s", "u", listOf(AiOption("a", "A"), AiOption("b", "B")))
        val x = AiExchange(q); x.start()
        assertIs<AiExchange.Step.Ask>(x.failed("连接中断"))
        val chosen = assertIs<AiExchange.Step.Chosen>(x.reply("{\"choice\":2}"))
        assertEquals("b", chosen.choice.option.move)
    }

    @Test fun aTimedOutCallIsNotAskedAgain() {
        val q = AiQuestion("s", "u", listOf(AiOption("a", "A"), AiOption("b", "B")))
        val x = AiExchange(q); x.start()
        // A model that ran out the clock would only do it again while the table waits: hand over at once.
        assertEquals("模型接口响应超时", assertIs<AiExchange.Step.GiveUp>(x.failed("模型接口响应超时", timedOut = true)).reason)
    }

    // ---------------------------------------------------------------- xiangqi

    @Test fun openingListsEveryLegalMove() {
        val q = assertNotNull(XiangqiQuestion.build(TableSession(TableGame.XIANGQI, 2).encode(), AiAssist.TACTICS))
        assertEquals(44, q.options.size)
        assertTrue(q.options.any { it.label.startsWith("炮二平五（H8→E8）") }, q.options.joinToString { it.label })
        assertTrue("轮到你（红方）" in q.user)
        q.options.forEach { assertNotNull(TableAction.decode(it.move) as? TableAction.Move) }
    }

    @Test fun replayFollowsTheSession() {
        val s = TableSession(TableGame.XIANGQI, 2)
        assertTrue(s.apply(TableAction.Move(7, 7, 4, 7), 0))
        val q = assertNotNull(XiangqiQuestion.build(s.encode(), AiAssist.NONE))
        assertTrue("轮到你（黑方）" in q.user)
        assertTrue("红：炮二平五" in q.user, q.user)
    }

    @Test fun flagsMateAndFreeCaptures() {
        // Red chariot can mate on the back rank; a black horse stands loose in front of red's cannon.
        val s = ChessState.fromPieces(ChessSide.RED, mapOf(
            ChessPosition(4, 0) to ChessPiece(ChessSide.BLACK, ChessPieceType.KING),
            ChessPosition(4, 1) to ChessPiece(ChessSide.BLACK, ChessPieceType.SOLDIER),
            ChessPosition(0, 5) to ChessPiece(ChessSide.BLACK, ChessPieceType.HORSE),
            ChessPosition(0, 1) to ChessPiece(ChessSide.RED, ChessPieceType.CHARIOT),
            ChessPosition(8, 8) to ChessPiece(ChessSide.RED, ChessPieceType.CHARIOT),
            ChessPosition(4, 9) to ChessPiece(ChessSide.RED, ChessPieceType.KING),
        ))
        val game = ChineseChessGame(s)
        val q = assertNotNull(XiangqiQuestion.buildFor(game, AiAssist.TACTICS))
        assertTrue(q.options.any { "将死对方" in it.label }, q.options.joinToString("\n") { it.label })
        assertTrue(Regex("可以白吃的对方子：.*马A6").containsMatchIn(q.user), q.user)
    }

    @Test fun tellsTheModelWhereALoopLeads() {
        val game = ChineseChessGame(ChessState.fromPieces(ChessSide.RED, mapOf(
            ChessPosition(3, 9) to ChessPiece(ChessSide.RED, ChessPieceType.KING),
            ChessPosition(4, 0) to ChessPiece(ChessSide.BLACK, ChessPieceType.KING),
            ChessPosition(0, 5) to ChessPiece(ChessSide.RED, ChessPieceType.CHARIOT))))
        fun play(fx: Int, fy: Int, tx: Int, ty: Int) = assertTrue(game.play(ChessPosition(fx, fy), ChessPosition(tx, ty)))
        fun label(ty: Int) = assertNotNull(XiangqiQuestion.buildFor(game, AiAssist.NONE)).options
            .singleOrNull { it.move == TableAction.Move(0, 1 - ty, 0, ty).encode() }?.label
        play(0, 5, 0, 0); play(4, 0, 4, 1)
        assertFalse("循环" in assertNotNull(label(1)))
        val seen = ArrayList<String?>()
        // Red checks on rank 1 and 2 in turn, the king steps to and fro.
        repeat(7) { n ->
            val ty = 1 - n % 2
            seen += label(ty)
            if (seen.last() != null) { play(0, 1 - ty, 0, ty); play(4, ty, 4, 1 - ty) }
        }
        assertTrue(seen.any { it != null && "继续重复会判负" in it }, "$seen")
        assertTrue(seen.any { it != null && "再重复就判负" in it }, "$seen")
        assertNull(seen.last(), "the losing move must not be offered: $seen")
    }

    @Test fun engineAssistMarksOneMove() {
        val q = assertNotNull(XiangqiQuestion.build(TableSession(TableGame.XIANGQI, 2).encode(), AiAssist.ENGINE))
        assertEquals(1, q.options.count { "【内置电脑推荐】" in it.label })
    }

    // ---------------------------------------------------------------- card tables

    private fun firstDecision(game: TableGame, seats: Int, assist: AiAssist): Pair<com.kc.board.shared.deal.DealSession, AiQuestion> {
        val random = Random(7)
        val table = assertNotNull(DealGames.create(game, DealGames.defaultRules(game), seats, random))
        repeat(40) {
            val seat = table.waiting().minOrNull() ?: error("nobody to act")
            val q = DealQuestion.build(game, table.view(seat), assist, Random(1))
            if (q != null && q.options.size > 1) return table to q
            table.act(seat, table.computerMove(seat, 1, random)!!)
        }
        error("no real decision reached")
    }

    /** 喜钱 changes what a hand is worth, so the model has to hear of it; without it the question stays as it was. */
    @Test fun zhajinhuaQuestionTellsOfTheBonus() {
        fun system(rules: ZhajinhuaRules): String {
            val table = assertNotNull(DealGames.create(TableGame.ZHAJINHUA, rules.encode(), 3, Random(7)))
            return assertNotNull(DealQuestion.build(TableGame.ZHAJINHUA, table.view(table.waiting().min()), AiAssist.NONE)).system
        }
        val with = system(ZhajinhuaRules(bonus = 10))
        assertTrue("10 倍底注的喜钱" in with && "豹子赢加倍" in with, with)
        assertTrue("喜钱" !in system(ZhajinhuaRules()))
    }

    @Test fun cardQuestionsOfferOnlyLegalMoves() {
        for (game in DealQuestion.games) for (assist in AiAssist.entries) {
            val (table, q) = firstDecision(game, 3, assist)
            val seat = table.waiting().min()
            for (option in q.options) {
                val copy = assertNotNull(DealGames.restore(game, table.encode(), Random(3)))
                assertTrue(copy.act(seat, option.move), "$game: ${option.label} (${option.move}) should be legal")
            }
            assertTrue("号位" in q.user)
            if (assist == AiAssist.ENGINE) assertTrue(q.options.count { "【内置电脑建议】" in it.label } <= 1)
        }
    }
}
