package com.kc.board.shared.deal.mahjong

import com.kc.board.shared.deal.DealText

private const val NONE = "-"

private fun tilesOrNone(tiles: List<Tile>?): String = tiles?.let { Tile.encodeAll(it) } ?: NONE

private fun decodeTilesOrNone(text: String): List<Tile>? =
    if (text == NONE) null else requireNotNull(Tile.decodeAll(text))

/** Wire form of a view. Other seats' hands never appear; a missing list is written as "-". */
fun MahjongView.encode(): String {
    val w = DealText.Writer().raw("MJV1").text(rules.encode()).int(viewer).int(revision).int(hand).int(phase.ordinal)
    w.int(seats.size)
    for (s in seats) {
        w.int(s.seat).int(s.score).bool(s.dealer).raw(Tile.encodeAll(s.flowers)).raw(encodeMelds(s.melds)).int(s.handCount)
            .raw(Tile.encodeAll(s.discards)).raw(tilesOrNone(s.revealed)).bool(s.ready)
    }
    w.raw(Tile.encodeAll(myHand)).raw(drawn?.encode() ?: NONE).int(wallRemaining).ints(dice).bool(baozi).int(active)
    w.raw(lastDiscard?.encode() ?: NONE)
    w.raw(actions.joinToString(DealText.LIST.toString()) { it.encode() })
    w.raw(Tile.encodeAll(waits)).int(log.size)
    for (l in log) w.text(l)
    w.ints(winners).bool(selfDrawn).int(discarder).int(breakdown.size)
    for (b in breakdown) w.text(b)
    w.ints(lastResults).int(latest).raw(winTile?.encode() ?: NONE)
    return w.toString()
}

object MahjongViewCodec {
    fun decode(text: String): MahjongView? = runCatching {
        val r = DealText.Reader(text)
        require(r.raw() == "MJV1")
        val rules = requireNotNull(MahjongRules.decode(r.text()))
        val viewer = r.int(-1..3)
        val revision = r.int(0..Int.MAX_VALUE)
        val hand = r.int(1..Int.MAX_VALUE)
        val phase = MahjongPhase.entries[r.int(0..MahjongPhase.entries.lastIndex)]
        val n = r.int(4..4)
        val seats = List(n) { i ->
            val seat = r.int(0..3)
            require(seat == i)
            val score = r.int()
            val dealer = r.bool()
            val flowers = requireNotNull(Tile.decodeAll(r.raw()))
            require(flowers.all { it.isFlower })
            val melds = decodeMelds(r.raw(), true)
            val handCount = r.int(0..14)
            val discards = requireNotNull(Tile.decodeAll(r.raw()))
            val revealed = decodeTilesOrNone(r.raw())
            val ready = r.bool()
            MahjongSeatView(seat, score, dealer, flowers, melds, handCount, discards, revealed, ready)
        }
        val myHand = requireNotNull(Tile.decodeAll(r.raw()))
        val drawn = r.raw().let { if (it == NONE) null else requireNotNull(Tile.decode(it)) }
        val wallRemaining = r.int(0..152)
        val dice = r.ints()
        require(dice.size == 2 && dice.all { it in 1..6 })
        val baozi = r.bool()
        val active = r.int(-1..3)
        val lastDiscard = r.raw().let { if (it == NONE) null else requireNotNull(Tile.decode(it)) }
        val actionText = r.raw()
        val actions = if (actionText.isEmpty()) emptyList() else
            actionText.split(DealText.LIST).map { requireNotNull(MahjongMove.decode(it)) }
        val waits = requireNotNull(Tile.decodeAll(r.raw()))
        val logN = r.int(0..12)
        val log = List(logN) { r.text() }
        val winners = r.ints()
        require(winners.all { it in 0..3 })
        val selfDrawn = r.bool()
        val discarder = r.int(-1..3)
        val bn = r.int(0..4)
        val breakdown = List(bn) { r.text() }
        val lastResults = r.ints()
        val latest = r.int(-1..3)
        val winTile = r.raw().let { if (it == NONE) null else requireNotNull(Tile.decode(it)) }
        r.end()
        require(lastResults.isEmpty() || lastResults.size == 4)
        MahjongView(rules, viewer, revision, hand, phase, seats, myHand, drawn, wallRemaining, dice, (baozi),
            active, lastDiscard, actions, waits, log, winners, selfDrawn, discarder, breakdown, lastResults, latest, winTile)
    }.getOrNull()
}
