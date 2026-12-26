package com.kc.board.shared.score

import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.table.TableGame

/**
 * What was won and lost in a room, kept by person and by game. People change seats, take turns at a board and come back
 * after leaving, and the room moves on to other games, while a score sheet has a column for every seat of the present
 * one: [sheet] makes that out of this.
 */
class RoomLedger {
    /**
     * One result, or one change by hand. [deltas] has everybody who took part, 0 included, [hits] who sent planes back and
     * [hands] the rare hand somebody won with.
     */
    class Line(
        val game: TableGame, val kind: ScoreKind, val deltas: Map<String, Int>, val note: String, val at: Long,
        val author: String = "", val hits: Map<String, Int> = emptyMap(), val hands: Map<String, String> = emptyMap(),
    )

    private val names = LinkedHashMap<String, String>()
    /** Who somebody is, by the sign they are known by. */
    private val signs = HashMap<String, String>()
    private val log = ArrayList<Line>()
    private val carried = HashMap<TableGame, HashMap<String, Int>>()
    private var count = 0

    val lines: List<Line> get() = log

    fun name(person: String): String = names[person].orEmpty()

    /**
     * Who has come in: the person known by [sign] (their account, or their device's key for this room) if that one is not
     * here already ([here] are), or somebody new. A device without a sign, on a version before 2.2.0, is known by a nickname
     * its owner has chosen; the one everybody starts with says nothing.
     */
    fun arrive(name: String, sign: String, here: Collection<String>): String {
        val known = if (sign.isNotEmpty()) signs[sign]
            else names.entries.lastOrNull { it.value == name && name != PlayerNickname.DEFAULT && it.key.startsWith(PERSON) && it.key !in signs.values }?.key
        if (known != null && known !in here) return known.also { rename(it, name) }
        return stranger(name).also { if (sign.isNotEmpty() && known == null) signs[sign] = it }
    }

    /** Somebody new, whatever they are called. */
    fun stranger(name: String): String = "$PERSON${++count}".also { names[it] = name }

    fun rename(person: String, name: String) { names[person] = name }

    /** [seats]: the person at every seat, in the order of [deltas]. The note may speak of "2 号位", who is named here and now. */
    fun record(game: TableGame, seats: List<String>, deltas: List<Int>, note: String, at: Long, hits: List<Int> = emptyList()) {
        require(seats.size == deltas.size)
        // Read while the note still speaks of seats: a nickname may well be the name of a hand.
        val parts = note.split('；')
        val hands = seats.indices.filter { deltas[it] > 0 }.mapNotNull { seat ->
            // Several may have won a part of it, each with a hand of their own.
            val own = parts.singleOrNull() ?: parts.firstOrNull { "${seat + 1} 号位" in it }.orEmpty()
            HANDS.firstOrNull { it in own }?.let { seats[seat] to it }
        }.toMap()
        var text = note
        for (seat in seats.indices.reversed()) text = text.replace("${seat + 1} 号位", name(seats[seat]))
        append(Line(game, ScoreKind.RESULT, seats.zip(deltas).toMap(), text, at,
            hits = seats.zip(hits).filter { it.second > 0 }.toMap(), hands = hands))
    }

    fun adjust(game: TableGame, person: String, delta: Int, note: String, author: String, at: Long): Boolean {
        if (delta == 0 || delta !in -ScoreBook.MAX_ADJUST..ScoreBook.MAX_ADJUST) return false
        append(Line(game, ScoreKind.ADJUST, mapOf(person to delta), note, at, author)); return true
    }

    /** Clears the sheet of one game; the others keep theirs. */
    fun reset(game: TableGame, author: String, at: Long) {
        log.removeAll { it.game == game }; carried.remove(game)
        log += Line(game, ScoreKind.RESET, emptyMap(), "清零", at, author)
    }

    private fun append(line: Line) {
        log += line
        if (log.count { it.game == line.game } <= KEPT) return
        val old = log.removeAt(log.indexOfFirst { it.game == line.game })
        val sums = carried.getOrPut(line.game) { HashMap() }
        for ((person, delta) in old.deltas) sums[person] = (sums[person] ?: 0) + delta
    }

    /**
     * The score sheet of [game] for the people at the table now, a column each: their own results wherever they sat, and
     * no line that none of them had a part in. At most [limit] lines; older ones are in the totals only.
     */
    fun sheet(game: TableGame, seats: List<String>, limit: Int = ScoreBook.LIMIT): ScoreBook {
        val mine = log.filter { line -> line.game == game && (line.kind == ScoreKind.RESET || seats.any { it in line.deltas }) }
        val old = mine.dropLast(limit)
        return ScoreBook.of(seats.map(::name),
            seats.map { person -> (carried[game]?.get(person) ?: 0) + old.sumOf { it.deltas[person] ?: 0 } },
            mine.takeLast(limit).map { line -> ScoreEntry(line.kind, seats.map { line.deltas[it] ?: 0 }, line.note, line.at, line.author) })
    }

    companion object {
        /** People's keys start with this; those of computers and of seats nobody has had yet do not. */
        const val PERSON = "p"
        /** More of one game than an evening has, so the evening's report misses nothing. */
        private const val KEPT = 4000
        /** Hands worth a word, the rarest first. */
        private val HANDS = listOf("皇家同花顺", "同花顺", "四条", "豹子", "顺金", "葫芦", "春天", "反春", "黑杰克", "清一色", "七对", "混一色", "对对胡")
    }
}
