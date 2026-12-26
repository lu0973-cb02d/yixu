package com.kc.board.net

import com.kc.board.shared.deal.DealText
import com.kc.board.shared.table.TableGame

/** What one player of a board for two may ask the other for while they play. The numbers travel: append only. */
enum class AskKind(val title: String) {
    DRAW("求和"), UNDO("悔棋");

    companion object {
        /** What there is to ask for at a game, in the order of the buttons. */
        fun at(game: TableGame): List<AskKind> = when (game) {
            TableGame.XIANGQI -> listOf(UNDO, DRAW)
            TableGame.GOMOKU -> listOf(UNDO)
            else -> emptyList()
        }
    }
}

/** How a question ended. The numbers travel: append only. */
enum class AskEnd { AGREED, REFUSED, UNANSWERED, WITHDRAWN, PLAYED_ON }

/** Why something cannot be asked for at this moment. The numbers travel: append only. */
enum class AskBar {
    /** A question is open already. */
    OPEN,
    /** There is no move of one's own to take back. */
    NOTHING,
    /** The other device is on a version before 2.3.0. */
    OLD,
    /** The other player said no a moment ago. */
    REFUSED,
    /** The other player is not connected. */
    AWAY;

    fun text(kind: AskKind): String = when (this) {
        OPEN -> "先等这次有结果"
        NOTHING -> "你还没有走过棋"
        OLD -> "对手的弈叙还是旧版本，更新后才能${kind.title}"
        REFUSED -> if (kind == AskKind.UNDO) "对手刚才没同意，再走一步才能悔棋" else "对手刚才没同意，再走几步才能求和"
        AWAY -> "对手不在线"
    }
}

/** One question: its number in the room, what for, and the seat of whoever asks. */
data class RoomAsk(val id: Int, val kind: AskKind, val seat: Int)

/**
 * What somebody at the table is told about questions there: the [open] one, how the [last] one ended, and in [mine] what
 * they may ask for themselves now, with the reason where they may not. What makes no sense at the moment is not in it.
 */
data class RoomAsks(
    val open: RoomAsk? = null,
    val last: RoomAsk? = null,
    val end: AskEnd? = null,
    val mine: Map<AskKind, AskBar?> = emptyMap(),
) {
    fun encode(): String = DealText.Writer().apply {
        for (ask in listOf(open, last)) int(ask?.id ?: 0).int(ask?.kind?.ordinal ?: 0).int(ask?.seat ?: 0)
        int(end?.ordinal ?: 0)
        for (kind in AskKind.entries) int(if (kind !in mine) 0 else mine[kind]?.let { it.ordinal + 2 } ?: 1)
    }.toString()

    companion object {
        val NONE = RoomAsks()

        fun decode(text: String): RoomAsks? = runCatching {
            val r = DealText.Reader(text)
            fun ask(): RoomAsk? {
                val id = r.int(0..Int.MAX_VALUE); val kind = AskKind.entries[r.int(AskKind.entries.indices)]; val seat = r.int(0..1)
                return if (id == 0) null else RoomAsk(id, kind, seat)
            }
            val open = ask(); val last = ask()
            val end = AskEnd.entries[r.int(AskEnd.entries.indices)].takeIf { last != null }
            val mine = LinkedHashMap<AskKind, AskBar?>()
            for (kind in AskKind.entries) {
                val code = r.int(0..AskBar.entries.size + 1)
                if (code > 0) mine[kind] = if (code == 1) null else AskBar.entries[code - 2]
            }
            RoomAsks(open, last, end, mine)
        }.getOrNull()
    }
}

/**
 * The open question as the table's dock shows it: with 同意 and 不同意 for whoever is asked, with 收回 for whoever asks, and
 * in words alone for those who watch. Nothing stands still meanwhile: making a move is an answer too.
 */
class RoomQuestion(val ask: RoomAsk, val mine: Boolean, val forMe: Boolean, private val name: String, private val steps: Int) {
    val title: String get() = when {
        forMe -> if (ask.kind == AskKind.DRAW) "对手求和" else "对手想悔棋"
        mine -> "等对手回应"
        else -> name + if (ask.kind == AskKind.DRAW) "求和" else "想悔棋"
    }
    val detail: String get() = when {
        forMe && ask.kind == AskKind.DRAW -> "同意就算和棋"
        forMe -> if (steps > 1) "同意就退回两步" else "同意就退回一步"
        mine -> if (ask.kind == AskKind.DRAW) "已提出求和" else "已请对手同意悔棋"
        else -> "等对方回应"
    }
}

/** The question that is open at this board now, or null. */
fun RoomState.question(): RoomQuestion? {
    val board = table ?: return null
    val ask = asks.open ?: return null
    if (phase != RoomPhase.PLAYING || board.finished || endedEarly) return null
    // Asked while it is one's own turn, the other's reply goes back as well.
    return RoomQuestion(ask, ask.seat == mySeat, mySeat >= 0 && ask.seat != mySeat,
        members.find { it.seat == ask.seat }?.name ?: "棋手", if (board.turnSeat == ask.seat) 2 else 1)
}

/** What became of the last question, in words for whoever sits at [mySeat] (-1 watches); null where there is nothing to say. */
fun RoomAsks.outcome(mySeat: Int): String? {
    val ask = last ?: return null
    val draw = ask.kind == AskKind.DRAW
    return when (end ?: return null) {
        // A draw is announced as the end of the game.
        AskEnd.AGREED -> if (draw) null else if (mySeat == ask.seat) "对手同意悔棋，请重新走" else if (mySeat >= 0) "已同意悔棋，等对手重走" else "双方同意悔棋，已退回"
        AskEnd.REFUSED -> if (mySeat == ask.seat) "对手不同意${ask.kind.title}" else null
        AskEnd.UNANSWERED -> if (mySeat == ask.seat) "对手没有回应" else null
        AskEnd.WITHDRAWN -> if (mySeat >= 0 && mySeat != ask.seat) "对手收回了${ask.kind.title}" else null
        AskEnd.PLAYED_ON -> if (mySeat != ask.seat) null else if (draw) "对手继续走棋，没有同意和棋" else "对手先走了棋，要悔棋请再提一次"
    }
}
