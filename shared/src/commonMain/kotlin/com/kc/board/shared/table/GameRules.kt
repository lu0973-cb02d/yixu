package com.kc.board.shared.table

import com.kc.board.shared.deal.DealGames
import com.kc.board.shared.games.ludo.LudoMode

/** The rules of a room's game as one line of text: card tables have their own, of the board games 飞行棋 has kinds. */
object GameRules {
    fun standard(game: TableGame): String = if (game.isDeal) DealGames.defaultRules(game) else ""

    fun valid(game: TableGame, rules: String): Boolean = when {
        game.isDeal -> DealGames.validRules(game, rules)
        game == TableGame.LUDO -> LudoMode.of(rules) != null
        else -> rules.isEmpty()
    }

    /** What to tell people who join. */
    fun summary(game: TableGame, rules: String): List<String> = when {
        game.isDeal -> DealGames.summary(game, rules)
        game == TableGame.LUDO -> listOfNotNull(LudoMode.of(rules)?.let { "${it.title}：${it.about}" })
        else -> emptyList()
    }
}
