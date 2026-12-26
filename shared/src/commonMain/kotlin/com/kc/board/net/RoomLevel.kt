package com.kc.board.net

import com.kc.board.shared.deal.DealText
import com.kc.board.shared.deal.doudizhu.DoudizhuRules
import com.kc.board.shared.deal.zhajinhua.ZhajinhuaRules
import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.table.TableGame

/**
 * What a device can do in a room beyond version 2.1.3. The version of the wire stays as it is, so friends who have not
 * updated yet still sit at the same table: a room says its level in a way they pass over ([Update.Extra]), and only a
 * room that did is told a level ([Request.Able]) or anything else that is new.
 */
object RoomLevel {
    /** 2.2.0 was 1: 苏州麻将, 不洗牌, 喜钱, 快速局, 表情, another game in the same room, the evening's report. */
    const val NOW = 2

    /** 2.3.0: 悔棋 and 求和 in rooms, stickers of one's own. */
    const val ASKS = 2

    /** The level everybody needs at a table with this game and these rules. */
    fun of(game: TableGame, rules: String): Int = when (game) {
        TableGame.MAHJONG -> 1
        TableGame.LUDO -> if (rules.isNotEmpty()) 1 else 0
        TableGame.DOUDIZHU -> if (DoudizhuRules.decode(rules)?.noShuffle == true) 1 else 0
        TableGame.ZHAJINHUA -> if ((ZhajinhuaRules.decode(rules)?.bonus ?: 0) > 0) 1 else 0
        else -> 0
    }

    const val TOO_OLD = "这张桌的玩法需要弈叙 2.2.0 或更新的版本，请先更新再进来"
}

/** Something said at the table: [seat] is -1 for somebody who watches. Either an [emote] or, by its key, a [picture] of their own. */
data class Saying(val seat: Int, val emote: Emote?, val name: String, val picture: String? = null) {
    companion object {
        fun of(extra: Update.Extra): Saying? = runCatching {
            val r = DealText.Reader(extra.data)
            val seat = r.int(-1..8)
            if (extra.kind == Update.Extra.SHOW) {
                val key = r.text().also { require(Stickers.validKey(it)) }
                return Saying(seat, null, PlayerNickname.saved(r.text()), key)
            }
            val id = r.int()
            Saying(seat, Emote.all.first { it.id == id }, PlayerNickname.saved(r.text()))
        }.getOrNull()
    }
}

/** Short things to say at the table. Their numbers travel between versions: append only. */
data class Emote(val id: Int, val text: String, val face: Boolean) {
    companion object {
        val all: List<Emote> = (listOf("稳了", "这也敢跟？", "快点呀，花都谢了", "打得漂亮", "手气真好", "再来一把", "别急，我想想", "承让承让").map { it to false } +
            listOf("👍", "😂", "😭", "😮", "🙏", "🎉").map { it to true }).mapIndexed { i, (text, face) -> Emote(i, text, face) }

        /** One person is heard once in this time, and a bubble stays up this long. */
        const val PAUSE = 2_000L
        const val SHOWN = 3_500L
    }
}
