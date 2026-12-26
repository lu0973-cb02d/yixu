package com.kc.board.shared.deal.mahjong

import kotlin.math.ceil

/**
 * How the cloth of a 苏州麻将 table is set out in the app and on the web page: the tiles of the others are as large as lets
 * everything they have laid down be seen at once, as a table on which the rivers have to be scrolled for is no use.
 * [width] and [height] are what is left beside the viewer's own tiles, in dp (or CSS pixels).
 */
class MahjongLayout(private val view: MahjongView, me: Int?, private val width: Double, private val height: Double, fontScale: Double = 1.0) {
    /** What somebody has laid down: the number of tiles of each set, discards and flowers. */
    private class Laid(val sets: List<Int>, val thrown: Int, val flowers: Int)

    // A 暗杠 of somebody else is known by one tile and still drawn as four.
    private fun laid(seat: Int) = view.seats[seat % 4].let { s -> Laid(s.melds.map { if (it.type == MeldType.PENG) 3 else 4 }, s.discards.size, s.flowers.size) }
    private val anchor = me ?: 0
    private val watching = me == null
    private val own = laid(anchor)
    /** 上家, 对家 and 下家. */
    private val others = listOf(laid(anchor + 3), laid(anchor + 2), laid(anchor + 1))
    private val line = LINE * maxOf(1.0, fontScale)

    /** Wide and low, as on a phone held sideways: the three others in a row. Else 对家 is above the middle, the two at the sides below. */
    val row: Boolean = width >= height * 1.45

    /** The cloth is large enough to show every flower. Told by its size alone: it does so all through a hand or not at all. */
    val flowers: Boolean = height >= if (row) 240.0 else 470.0

    /** Width of 对家's part and of the parts at the two sides. */
    private val top = if (row) (width - 2 * GAP) / 3 else width
    private val side = if (row) top else (width - GAP) / 2

    /** How much a seat's one line can say, [across] for 对家: everything, all but the number of tiles held, or name and flowers only. */
    fun says(across: Boolean): Says = (if (across) top else side).let { if (it >= 190) Says.ALL else if (it >= 128) Says.SHORT else Says.NAME }

    enum class Says { ALL, SHORT, NAME }

    private fun rows(seat: Laid, width: Double, tile: Double, sets: Boolean = true): Int {
        var rows = 1
        var x = 0.0
        fun put(w: Double) { if (x > 0 && x + w > width) { rows++; x = 0.0 }; x += w + 1 }
        if (sets) seat.sets.forEach { n -> put(n * tile + (n - 1) + SET_EDGE) }
        repeat(seat.thrown) { put(tile) }
        return rows
    }

    private fun tileHeight(tile: Double) = tile / RATIO + 2

    /** At least one row of tiles, so that the first throws do not push anything about. */
    private fun panel(seat: Laid, width: Double, tile: Double): Double {
        val inside = width - FRAME_SIDES
        val strip = if (!flowers || seat.flowers == 0) 0.0
            else ceil(seat.flowers * (flowerTile(tile) + 1) / (inside - FLOWER_LABEL)) * tileHeight(flowerTile(tile)) + 7
        return FRAME + line + strip + rows(seat, inside, tile) * tileHeight(tile)
    }

    private fun needed(tile: Double, river: Boolean, others: List<Laid> = this.others, own: Laid = this.own): Double {
        val (left, across, right) = others
        val seats = if (row) others.maxOf { panel(it, side, tile) }
            else panel(across, top, tile) + GAP + maxOf(panel(left, side, tile), panel(right, side, tile))
        val below = when {
            watching -> panel(own, width, tile) + GAP
            river && own.thrown > 0 -> rows(own, width - OWN_LABEL, tile, sets = false) * tileHeight(tile) + GAP
            else -> 0.0
        }
        return seats + GAP + MIDDLE + below
    }

    /** Sizes that hold a whole ordinary hand are not begun above, so that the table keeps its face; a small one begins at [FIRST] and gives way. */
    private val begin = LATE.let { late -> SIZES.indexOfFirst { it <= FIRST || needed(it, true, listOf(late, late, late), late) <= height } }
    private val fitting = SIZES.drop(begin).firstOrNull { needed(it, true) <= height }

    /** Width of the tiles laid down, by everybody. */
    val tile: Double = fitting ?: SIZES.last()

    /** One's own discards give way first where not everything has room; scrolling is the last resort ([fits] false). */
    val fits: Boolean = fitting != null || needed(tile, false) <= height
    val ownRiver: Boolean = !watching && own.thrown > 0 && (fitting != null || !fits)

    companion object {
        /** Width by height of a tile. */
        const val RATIO = .74
        /** The bar in the middle, the space between the parts, and the label before one's own discards. */
        const val MIDDLE = 30.0
        const val GAP = 5.0
        const val OWN_LABEL = 46.0
        /** Beside its rows of tiles a seat has one line of text and its frame: edges, padding and the space under the line. */
        const val LINE = 17.0
        private const val FRAME = 17.0
        private const val FRAME_SIDES = 16.0
        /** Around a set: two at each side and three to what follows. */
        private const val SET_EDGE = 7.0
        private const val FLOWER_LABEL = 32.0
        private val SIZES = listOf(26.0, 24.0, 22.0, 20.0, 18.5, 17.0, 15.5, 14.0, 13.0, 12.0, 11.0)
        private const val FIRST = 18.5
        /** What lies before each of the four when a hand has gone on for long. */
        private val LATE = Laid(listOf(3), 14, 8)

        /** Flowers are only counted, so they may be smaller than what is thrown. */
        fun flowerTile(tile: Double): Double = tile * .8

        /** Tiles of a hand laid open on [width]: all fourteen of them on one line, the last one apart. */
        fun handTile(width: Double): Double = minOf(22.0, (width - 21) / 14)
    }
}
