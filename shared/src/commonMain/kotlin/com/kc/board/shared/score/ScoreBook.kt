package com.kc.board.shared.score

import com.kc.board.shared.deal.DealText
import com.kc.board.shared.table.TableGame

enum class ScoreKind { RESULT, ADJUST, RESET }

/**
 * One line of the score history. [deltas] has one value per seat. For [ScoreKind.ADJUST] [author]
 * names who made the change; [note] is free text such as "补充筹码" or the hand summary.
 */
data class ScoreEntry(
    val kind: ScoreKind,
    val deltas: List<Int>,
    val note: String,
    val at: Long,
    val author: String = "",
) {
    /** [note] without the "第 3 局：" or "第 3 手：" it was written with: the history numbers its lines itself. */
    val summary: String get() = note.replace(NUMBERED, "")

    private companion object { val NUMBERED = Regex("^第 ?\\d+ ?[局手]：") }
}

/**
 * A running score sheet for one table (local game kind or a nearby room). Totals always equal
 * [carried] plus the sum of the kept entries; the oldest entries fold into [carried] past [LIMIT].
 * A reset keeps a single RESET marker so the history still shows when the sheet was cleared.
 */
class ScoreBook private constructor(
    names: List<String>,
    carried: List<Int>,
    entries: List<ScoreEntry>,
) {
    var names: List<String> = names
        private set
    var carried: List<Int> = carried
        private set
    private val log = entries.toMutableList()
    val entries: List<ScoreEntry> get() = log

    val seats: Int get() = names.size
    val totals: List<Int> get() = List(seats) { s -> carried[s] + log.sumOf { it.deltas[s] } }
    val rounds: Int get() = log.count { it.kind == ScoreKind.RESULT }

    constructor(names: List<String>) : this(names, List(names.size) { 0 }, emptyList())

    init {
        require(names.size in 1..MAX_SEATS && carried.size == names.size)
        require(log.all { it.deltas.size == names.size })
    }

    fun rename(seat: Int, name: String) {
        if (seat !in names.indices) return
        names = names.toMutableList().also { it[seat] = clean(name, 24) }
    }

    fun record(deltas: List<Int>, note: String, at: Long) {
        require(deltas.size == seats)
        append(ScoreEntry(ScoreKind.RESULT, deltas, clean(note, 80), at))
    }

    fun adjust(seat: Int, delta: Int, note: String, author: String, at: Long): Boolean {
        if (seat !in 0 until seats || delta == 0 || delta !in -MAX_ADJUST..MAX_ADJUST) return false
        append(ScoreEntry(ScoreKind.ADJUST, List(seats) { if (it == seat) delta else 0 }, clean(note, 40), at, clean(author, 24)))
        return true
    }

    /**
     * Withdraws the newest automatic result (a finished game was taken back by undo). Points changed by hand since then
     * stay; after a reset there is nothing left to withdraw.
     */
    fun retractLast(): Boolean {
        val last = log.indexOfLast { it.kind != ScoreKind.ADJUST }
        if (last < 0 || log[last].kind != ScoreKind.RESULT) return false
        log.removeAt(last); return true
    }

    fun reset(author: String, at: Long) {
        log.clear(); carried = List(seats) { 0 }
        log += ScoreEntry(ScoreKind.RESET, List(seats) { 0 }, "清零", at, clean(author, 24))
    }

    private fun append(entry: ScoreEntry) {
        log += entry
        while (log.size > LIMIT) {
            val old = log.removeAt(0)
            carried = carried.mapIndexed { s, v -> v + old.deltas[s] }
        }
    }

    fun encode(): String {
        val w = DealText.Writer().raw("SB1").int(seats)
        names.forEach { w.text(it) }
        w.ints(carried).int(log.size)
        for (e in log) w.int(e.kind.ordinal).ints(e.deltas).text(e.note).raw(e.at.toString()).text(e.author)
        return w.toString()
    }

    fun copy(): ScoreBook = ScoreBook(names, carried, log.toList())

    companion object {
        /** A sheet made up elsewhere, see [RoomLedger.sheet]. */
        internal fun of(names: List<String>, carried: List<Int>, entries: List<ScoreEntry>) =
            ScoreBook(names.map { clean(it, 24) }, carried, entries.map { it.copy(note = clean(it.note, 80), author = clean(it.author, 24)) })

        const val LIMIT = 400
        const val MAX_SEATS = 9
        const val MAX_ADJUST = 1_000_000

        fun decode(text: String): ScoreBook? = runCatching {
            val r = DealText.Reader(text)
            require(r.raw() == "SB1")
            val seats = r.int(1..MAX_SEATS)
            val names = List(seats) { clean(r.text(), 24) }
            val carried = r.ints().also { require(it.size == seats) }
            val count = r.int(0..LIMIT)
            val entries = List(count) {
                ScoreEntry(ScoreKind.entries[r.int()], r.ints().also { require(it.size == seats) },
                    clean(r.text(), 80), r.raw().toLong(), clean(r.text(), 24))
            }
            r.end()
            ScoreBook(names, carried, entries)
        }.getOrNull()

        private fun clean(text: String, max: Int): String =
            text.filter { it >= ' ' }.trim().take(max)
    }
}

/**
 * How things stand after a game, for the line under its result; null while there is nothing to tell. [mine] is the
 * reader's own column, if they have one. At a board the games won count, at a card table the points of all its hands.
 */
fun ScoreBook.standing(game: TableGame, mine: Int?): String? {
    val results = entries.filter { it.kind == ScoreKind.RESULT }
    if (game.isDeal) {
        if (mine == null || mine !in 0 until seats || results.size < 2) return null
        return "累计 " + results.sumOf { it.deltas[mine] }.let { if (it > 0) "+$it" else "$it" }
    }
    if (seats == 2) {
        val a = if (mine == 1) 1 else 0; val b = 1 - a
        // Of the games these two played against each other; either may have played others at this board.
        fun won(seat: Int) = results.count { it.deltas[seat] > 0 && it.deltas[1 - seat] < 0 }
        if (won(a) + won(b) == 0) return null
        return if (mine == null) "${names[a]} ${won(a)} 比 ${won(b)} ${names[b]}" else "现在 ${won(a)} 比 ${won(b)}"
    }
    val won = List(seats) { seat -> results.count { it.deltas[seat] > 0 } }
    return won.indices.filter { won[it] > 0 }.sortedByDescending { won[it] }.joinToString("，") { "${names[it]} ${won[it]} 胜" }.ifEmpty { null }
}

/** Zero-sum points for a finished board game: gomoku/xiangqi ±1; ludo winner +(n−1), others −1. */
fun boardResultDeltas(game: TableGame, players: Int, winner: Int?): List<Int> {
    if (winner == null || winner !in 0 until players) return List(players) { 0 }
    require(!game.isDeal)
    return List(players) { if (it == winner) players - 1 else -1 }
}
