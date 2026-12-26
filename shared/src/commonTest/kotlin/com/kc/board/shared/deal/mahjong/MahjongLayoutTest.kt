package com.kc.board.shared.deal.mahjong

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Every river has to be in sight on every phone, up to the last tile of the wall. */
class MahjongLayoutTest {
    /** What is left beside one's own tiles, as measured on screens: name to width and height. */
    private val cloths = listOf(
        "large phone upright" to (351.0 to 440.0), "phone upright" to (334.0 to 379.0), "small phone upright" to (308.0 to 204.0),
        "phone held sideways" to (476.0 to 160.0), "small phone held sideways" to (347.0 to 138.0), "tablet" to (330.0 to 420.0),
        "computer" to (590.0 to 285.0),
    )

    private fun eachView(hands: Int, check: (MahjongView) -> Unit) {
        val table = MahjongTable(MahjongRules(), Random(3))
        val random = Random(4)
        while (hands >= assertNotNull(MahjongViewCodec.decode(table.view(0))).hand) {
            val seat = table.waiting().min()
            check(assertNotNull(MahjongViewCodec.decode(table.view(0))))
            assertTrue(table.act(seat, assertNotNull(table.computerMove(seat, 1, random))))
        }
    }

    @Test fun allThatIsLaidDownStaysInSight() {
        val smallest = HashMap<String, Double>(); val scrolled = HashMap<String, Int>(); var views = 0
        val sizes = HashMap<String, HashMap<Double, Int>>()
        eachView(60) { view ->
            if (view.phase == MahjongPhase.SETTLED) return@eachView
            views++
            for ((name, size) in cloths) {
                val layout = MahjongLayout(view, 0, size.first, size.second)
                smallest[name] = minOf(smallest[name] ?: 99.0, layout.tile)
                sizes.getOrPut(name) { HashMap() }.let { it[layout.tile] = (it[layout.tile] ?: 0) + 1 }
                if (!layout.fits) scrolled[name] = (scrolled[name] ?: 0) + 1
                assertEquals(size.first > size.second * 1.45, layout.row, name)
            }
        }
        println("smallest tiles over $views views: $smallest, views that have to be scrolled: $scrolled")
        sizes.forEach { (name, of) -> println("$name: " + of.entries.sortedByDescending { it.key }.joinToString { "${it.key} in ${it.value * 100 / views}%" }) }
        // Large enough to be read at arm's length on an ordinary phone, never scrolled there, and of one size nearly all the time.
        for (name in listOf("large phone upright", "phone upright", "tablet", "computer")) {
            assertEquals(null, scrolled[name], name); assertTrue(smallest.getValue(name) >= 18.0, "$name ${smallest[name]}")
            assertTrue(sizes.getValue(name).values.max() * 100 >= 95 * views, "$name changes its size too often: ${sizes[name]}")
        }
        for (name in listOf("small phone upright", "phone held sideways")) assertTrue((scrolled[name] ?: 0) * 100 <= views, "$name ${scrolled[name]} of $views")
        assertTrue((scrolled["small phone held sideways"] ?: 0) * 10 <= views, "${scrolled["small phone held sideways"]} of $views")
    }

    @Test fun flowersAreShownThroughoutAHandOrNotAtAll() {
        eachView(2) { view ->
            for ((name, size) in cloths) assertEquals(name == "computer", MahjongLayout(view, 0, size.first, size.second).flowers, name)
        }
    }

    @Test fun aNarrowSeatSaysOnlyWhatFitsItsLine() {
        eachView(1) { view ->
            fun says(width: Double, height: Double, across: Boolean) = MahjongLayout(view, 0, width, height).says(across)
            assertEquals(listOf(MahjongLayout.Says.ALL, MahjongLayout.Says.SHORT), listOf(true, false).map { says(334.0, 379.0, it) })
            assertEquals(listOf(MahjongLayout.Says.NAME, MahjongLayout.Says.NAME), listOf(true, false).map { says(308.0, 204.0, it) })
            assertEquals(MahjongLayout.Says.ALL, says(590.0, 285.0, false))
        }
        assertEquals(22.0, MahjongLayout.handTile(360.0)); assertTrue(MahjongLayout.handTile(290.0) * 14 + 13 + 7 <= 290)
    }

    @Test fun whoWatchesSeesFourSeatsAndNoRiverOfTheirOwn() {
        eachView(1) { view ->
            val layout = MahjongLayout(view, null, 330.0, 560.0)
            assertTrue(layout.fits); assertTrue(!layout.ownRiver); assertTrue(layout.flowers)
        }
    }
}
