package com.kc.board.shared.score

import com.kc.board.net.roomTitle
import com.kc.board.shared.deal.DealText
import com.kc.board.shared.table.TableGame

/**
 * The evening in a few lines for the group chat: who won what at which game, and what is worth telling. Only good
 * things are told of people, and nothing of computers. [from] and [to] are the first and the last result.
 */
data class EveningReport(val from: Long, val to: Long, val games: List<String>, val highlights: List<String>) {
    fun encode(): String = DealText.Writer().raw(from.toString()).raw(to.toString()).int(games.size)
        .also { w -> (games + highlights).forEach { w.text(it) } }.toString()

    /** [day] is how the reader's device writes the date and the hours of the evening. */
    fun text(day: String): String = (listOf("弈叙战报 · $day") + games + highlights.map { "★ $it" }).joinToString("\n")

    companion object {
        /** At most this many lines about people, and people in one line; the report has to fit one message of a room. */
        private const val MOST = 5
        private const val CROWD = 9

        fun decode(text: String): EveningReport? = runCatching {
            val r = DealText.Reader(text)
            val from = r.raw().toLong(); val to = r.raw().toLong()
            val games = List(r.int(0..32)) { r.text() }
            EveningReport(from, to, games, buildList { while (r.more()) add(r.text()) })
        }.getOrNull()

        fun of(ledger: RoomLedger): EveningReport? {
            val results = ledger.lines.filter { it.kind == ScoreKind.RESULT }
            if (results.isEmpty()) return null
            fun human(person: String) = person.startsWith(RoomLedger.PERSON)
            // Not cut in the middle of an emoji.
            fun name(person: String) = ledger.name(person).take(16).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
            // As the tables count them.
            fun units(game: TableGame) = if (game.isDeal) "手" else "局"
            // Winning and losing at a board is one point; at a card table the points themselves are the news.
            fun board(game: TableGame) = !game.isDeal
            val byGame = results.groupBy { it.game }
            val people = results.flatMap { it.deltas.keys }.distinct().filter(::human)

            val games = byGame.map { (game, lines) ->
                val here = people.filter { person -> lines.any { person in it.deltas } }
                val standing = if (board(game)) here.map { person -> person to lines.count { (it.deltas[person] ?: 0) > 0 } }.filter { it.second > 0 }
                    else here.map { person -> person to lines.sumOf { it.deltas[person] ?: 0 } }
                val drawn = if (board(game)) lines.count { line -> line.deltas.values.all { it == 0 } } else 0
                "${game.roomTitle()} ${lines.size} ${units(game)}：" + (standing.sortedByDescending { it.second }.take(CROWD)
                    .map { (person, n) -> name(person) + if (board(game)) " $n 胜" else " ${signed(n)}" } +
                    listOfNotNull("和 $drawn 局".takeIf { drawn > 0 })).ifEmpty { listOf("电脑全胜") }.joinToString("，")
            }

            val highlights = ArrayList<String>()
            val cards = results.filter { !board(it.game) }
            cards.flatMap { line -> line.deltas.filter { human(it.key) && it.value > 0 }.map { Triple(line, it.key, it.value) } }
                .maxByOrNull { it.third }?.let { (line, person, won) ->
                    val hand = line.hands[person]?.let { "（$it）" }.orEmpty()
                    highlights += "最大一${units(line.game)}：${name(person)}在${line.game.roomTitle()}里赢 $won$hand"
                }
            byGame.flatMap { (game, lines) -> people.map { person -> Triple(game, person, longestRun(lines, person)) } }
                .maxByOrNull { it.third }?.takeIf { it.third >= 3 }?.let { (game, person, run) ->
                    highlights += "最长连胜：${name(person)}在${game.roomTitle()}里连赢 $run ${units(game)}"
                }
            byGame.filterKeys { !board(it) }.flatMap { (game, lines) ->
                people.mapNotNull { person ->
                    var sum = 0; var low = 0
                    for (line in lines) { sum += line.deltas[person] ?: 0; low = minOf(low, sum) }
                    if (low < 0 && sum > 0) Triple(game, person, low to sum) else null
                }
            }.maxByOrNull { it.third.second - it.third.first }?.let { (game, person, turn) ->
                highlights += "最大翻盘：${name(person)}在${game.roomTitle()}里从 ${turn.first} 打回 +${turn.second}"
            }
            people.map { person -> person to results.sumOf { it.hits[person] ?: 0 } }.maxByOrNull { it.second }?.takeIf { it.second >= 3 }?.let { (person, n) ->
                highlights += "撞机最多：${name(person)}把 $n 架飞机送回了机库"
            }
            val played = people.map { person -> person to results.count { person in it.deltas } }.sortedByDescending { it.second }
            if (results.size >= 5 && played.size > 1 && played[0].second > played[1].second)
                highlights += "最捧场：${name(played[0].first)}一共打了 ${played[0].second} 局"
            return EveningReport(results.minOf { it.at }, results.maxOf { it.at }, games, highlights.take(MOST))
        }

        private fun longestRun(lines: List<RoomLedger.Line>, person: String): Int {
            var run = 0; var best = 0
            for (line in lines) { val delta = line.deltas[person] ?: continue; run = if (delta > 0) run + 1 else 0; best = maxOf(best, run) }
            return best
        }

        private fun signed(n: Int) = if (n > 0) "+$n" else "$n"
    }
}
