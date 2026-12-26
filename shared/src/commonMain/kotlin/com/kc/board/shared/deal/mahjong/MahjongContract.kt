package com.kc.board.shared.deal.mahjong

import com.kc.board.shared.deal.DealText

/**
 * 苏州麻将 contract shared by the engine, computer players and the Android table (rules: docs/suzhou_mahjong_rules.md).
 * Declarations here are the interface: members may be added, but not renamed or removed.
 *
 * Points, not chips: seats start at 0; a win moves `total flowers × pointPerFlower` (zero-sum).
 */

enum class TileSuit(val code: Char, val ranks: Int, val copies: Int, val flower: Boolean) {
    WAN('m', 9, 4, false), TIAO('s', 9, 4, false), TONG('p', 9, 4, false),
    /** 东南西北 = 1..4. */
    WIND('z', 4, 4, false),
    /** 中发白 = 1..3; flowers in 苏州麻将. */
    DRAGON('d', 3, 4, true),
    /** 百搭: four identical flower tiles (not wild). */
    BAIDA('b', 1, 4, true),
    /** 春夏秋冬 = 1..4. */
    SEASON('f', 4, 1, true),
    /** 梅兰竹菊 = 1..4. */
    PLANT('g', 4, 1, true),
    /** 老鼠、财神、猫、聚宝盆 = 1..4. */
    ANIMAL('a', 4, 1, true),
}

/** One tile, encoded as two characters: rank digit then suit code, e.g. "5m", "1z" (东), "2d" (发), "1b" (百搭). */
data class Tile(val suit: TileSuit, val rank: Int) : Comparable<Tile> {
    init { require(rank in 1..suit.ranks) }

    val isFlower: Boolean get() = suit.flower
    val isWind: Boolean get() = suit == TileSuit.WIND
    val isNumber: Boolean get() = suit == TileSuit.WAN || suit == TileSuit.TIAO || suit == TileSuit.TONG

    /** Chinese name, e.g. "五万", "东风", "红中", "梅". */
    val label: String get() = when (suit) {
        TileSuit.WAN -> NUMERALS[rank - 1] + "万"
        TileSuit.TIAO -> NUMERALS[rank - 1] + "条"
        TileSuit.TONG -> NUMERALS[rank - 1] + "筒"
        TileSuit.WIND -> "东南西北"[rank - 1] + "风"
        TileSuit.DRAGON -> listOf("红中", "发财", "白板")[rank - 1]
        TileSuit.BAIDA -> "百搭"
        TileSuit.SEASON -> "春夏秋冬"[rank - 1].toString()
        TileSuit.PLANT -> "梅兰竹菊"[rank - 1].toString()
        TileSuit.ANIMAL -> listOf("老鼠", "财神", "猫", "聚宝盆")[rank - 1]
    }

    fun encode(): String = "$rank${suit.code}"
    override fun toString(): String = encode()
    override fun compareTo(other: Tile): Int = compareValuesBy(this, other, { it.suit.ordinal }, { it.rank })

    companion object {
        private val NUMERALS = listOf("一", "二", "三", "四", "五", "六", "七", "八", "九")

        fun decode(text: String): Tile? {
            if (text.length != 2) return null
            val suit = TileSuit.entries.firstOrNull { it.code == text[1] } ?: return null
            val rank = text[0].digitToIntOrNull() ?: return null
            return if (rank in 1..suit.ranks) Tile(suit, rank) else null
        }

        fun encodeAll(tiles: List<Tile>): String = tiles.joinToString("") { it.encode() }
        fun decodeAll(text: String): List<Tile>? {
            if (text.length % 2 != 0) return null
            return text.chunked(2).map { decode(it) ?: return null }
        }

        /** The full 152-tile set: 124 hand tiles + 28 flowers. */
        fun set(): List<Tile> = buildList {
            for (suit in TileSuit.entries) for (rank in 1..suit.ranks) repeat(suit.copies) { add(Tile(suit, rank)) }
        }
    }
}

enum class WinThreshold(val title: String, val selfDrawn: Int, val discard: Int) {
    THREE_FOUR("3 花自摸 · 4 花放冲", 3, 4),
    TWO_THREE("2 花自摸 · 3 花放冲", 2, 3),
    NONE("不限花数", 0, 0),
}

data class MahjongRules(
    val pointPerFlower: Int = 1,
    val threshold: WinThreshold = WinThreshold.THREE_FOUR,
    val sevenPairs: Boolean = true,
    /** 豹子: when the two opening dice match, the hand's payments double. */
    val baozi: Boolean = true,
    /** 封顶 in flowers per payment; 0 = no cap. */
    val capFlowers: Int = 0,
    /** 一炮多响: everybody who can win on a discard does. Off: only the first of them after the discarder. */
    val multiWin: Boolean = false,
    val actionSeconds: Int = 0,
) {
    init {
        require(pointPerFlower in setOf(1, 2, 5, 10))
        require(capFlowers == 0 || capFlowers in setOf(50, 100, 200))
        require(actionSeconds in 0..120)
    }

    fun encode(): String = DealText.Writer().raw("SZ1").int(pointPerFlower).int(threshold.ordinal).bool(sevenPairs).bool(baozi)
        .int(capFlowers).bool(multiWin).int(actionSeconds).toString()

    fun summary(): List<String> = listOf(
        "每花 $pointPerFlower 分 · ${threshold.title}${if (threshold == WinThreshold.NONE) "就能胡" else "（门清不限）"}",
        listOfNotNull(if (sevenPairs) "可胡七对" else "不胡七对", "豹子翻倍".takeIf { baozi },
            if (capFlowers > 0) "封顶 $capFlowers 花" else "不封顶", if (multiWin) "一炮多响" else "一炮只响一家").joinToString(" · "),
        if (actionSeconds > 0) "行动限时 $actionSeconds 秒" else "不限时",
    )

    companion object {
        fun decode(text: String): MahjongRules? = runCatching {
            val r = DealText.Reader(text)
            require(r.raw() == "SZ1")
            MahjongRules(r.int(), WinThreshold.entries[r.int()], r.bool(), r.bool(), r.int(), r.bool(), r.int()).also { r.end() }
        }.getOrNull()
    }
}

enum class MeldType(val title: String) { PENG("碰"), MING_GANG("明杠"), BU_GANG("补杠"), AN_GANG("暗杠") }

/**
 * An exposed set. [tiles] has 3 (碰) or 4 (杠) tiles. [from] is the seat whose discard was claimed (-1 for 暗杠/补杠
 * from one's own draw). For other viewers an 暗杠 shows only one tile face up (the table hides the other three).
 */
data class Meld(val type: MeldType, val tiles: List<Tile>, val from: Int)

enum class MahjongPhase {
    /** The active seat has 14 tiles (after drawing) and must discard, declare a gang or win. */
    TURN,
    /** A tile was just discarded; other seats may win on it, 碰 or 杠, or pass. */
    CLAIM,
    /** The hand is over (win or exhausted wall); results stay until every seat is ready. */
    SETTLED,
}

data class MahjongSeatView(
    val seat: Int,
    /** Running point total for the sitting. */
    val score: Int,
    val dealer: Boolean,
    /** Flowers revealed in front of this seat. */
    val flowers: List<Tile>,
    val melds: List<Meld>,
    /** Tiles in hand (concealed). */
    val handCount: Int,
    /** This seat's discards in order (claimed ones excluded). */
    val discards: List<Tile>,
    /** Hand revealed at the end of the hand (winners and, on an exhausted wall, everyone), else null. */
    val revealed: List<Tile>?,
    val ready: Boolean,
)

data class MahjongView(
    val rules: MahjongRules,
    val viewer: Int,
    val revision: Int,
    val hand: Int,
    val phase: MahjongPhase,
    val seats: List<MahjongSeatView>,
    /** The viewer's concealed tiles sorted, without [drawn]. */
    val myHand: List<Tile>,
    /** The tile the viewer just drew (shown apart at the right), else null. */
    val drawn: Tile?,
    /** Tiles left in the wall. */
    val wallRemaining: Int,
    /** The two opening dice of this hand. */
    val dice: List<Int>,
    val baozi: Boolean,
    /** Seat whose turn it is (TURN) or who discarded (CLAIM); -1 when SETTLED. */
    val active: Int,
    /** The tile on the table waiting for claims (CLAIM), else null. */
    val lastDiscard: Tile?,
    /** Legal moves for the viewer now. */
    val actions: List<MahjongMove>,
    /** Tiles that would complete the viewer's hand (ignoring flower thresholds), when they have 13/10/7/4/1 concealed. */
    val waits: List<Tile>,
    val log: List<String>,
    /** During SETTLED: winners (empty = 荒庄), how they won, the discarder (-1 for 自摸). */
    val winners: List<Int>,
    val selfDrawn: Boolean,
    val discarder: Int,
    /** During SETTLED: one scoring breakdown line per winner, e.g. "2 号位：底花 5 + 硬花 3 + 软花 2 + 清一色 10 = 20 花". */
    val breakdown: List<String>,
    val lastResults: List<Int>,
    /** Seat whose last discard is the newest tile thrown; -1 before the first and once that tile was claimed. */
    val latest: Int,
    /** During SETTLED: the tile that completed the winning hand(s), else null (荒庄, or a win on the dealt hand). */
    val winTile: Tile?,
) {
    /** The viewer's 硬花 + 软花 as the hand stands, the figure 起胡 is measured by. */
    val myFlowers: Int get() = seats.getOrNull(viewer)?.let { me ->
        MahjongHands.flowersHeld(myHand + listOfNotNull(drawn), me.melds, me.flowers.size)
    } ?: 0

    /** 门清 as it stands (no 碰 or 明杠, or not one 花 at all): no 起胡 count applies. */
    val thresholdFree: Boolean get() = seats.getOrNull(viewer)?.let { me ->
        me.melds.all { it.type == MeldType.AN_GANG } || myFlowers == 0
    } ?: false

    /** The count line under the viewer's name. With a set on the table, 大门清 lasts only while there is no 花 at all. */
    val flowerLine: String get() = "花 $myFlowers · " + when {
        rules.threshold == WinThreshold.NONE -> "胡牌不限花数"
        seats.getOrNull(viewer)?.melds?.all { it.type == MeldType.AN_GANG } == true -> "门清，胡牌不限花数"
        thresholdFree -> "大门清：胡时仍无花才不限花数"
        else -> "自摸需 ${rules.threshold.selfDrawn} / 放冲需 ${rules.threshold.discard}"
    }

    /** Why a tile in [waits] would not win as the hand stands (the winning tile itself can change the count), else null. */
    fun waitNote(tile: Tile): String? {
        val me = seats.getOrNull(viewer) ?: return null
        fun wins(selfDrawn: Boolean) = MahjongHands.score(myHand + tile, me.melds, me.flowers.size, selfDrawn, false, tile, rules)
            ?.reaches(rules.threshold, selfDrawn) == true
        return when { !wins(true) -> "花不够"; !wins(false) -> "仅自摸"; else -> null }
    }

    val waitLine: String get() = "听牌：" + waits.joinToString("、") { t -> t.label + waitNote(t)?.let { "（$it）" }.orEmpty() }
}

/**
 * Moves on the wire: Discard "d<tile>", Win "h" (自摸 in TURN, 胡 on a discard in CLAIM), Peng "p",
 * Gang "g<tile>" (TURN: 暗杠 or 补杠 of that tile; CLAIM: 明杠 of the discard, tile = the discard),
 * Pass "x" (decline a claim), Next hand "n". Flowers are revealed and replaced automatically.
 */
sealed interface MahjongMove {
    data class Discard(val tile: Tile) : MahjongMove
    data object Win : MahjongMove
    data object Peng : MahjongMove
    data class Gang(val tile: Tile) : MahjongMove
    data object Pass : MahjongMove
    data object Next : MahjongMove

    fun encode(): String = when (this) {
        is Discard -> "d" + tile.encode()
        Win -> "h"; Peng -> "p"; Pass -> "x"; Next -> "n"
        is Gang -> "g" + tile.encode()
    }

    companion object {
        fun decode(text: String): MahjongMove? = when {
            text == "h" -> Win; text == "p" -> Peng; text == "x" -> Pass; text == "n" -> Next
            text.length == 3 && text[0] == 'd' -> Tile.decode(text.substring(1))?.let(::Discard)
            text.length == 3 && text[0] == 'g' -> Tile.decode(text.substring(1))?.let(::Gang)
            else -> null
        }
    }
}
