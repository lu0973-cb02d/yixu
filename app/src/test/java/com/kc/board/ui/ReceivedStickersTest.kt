package com.kc.board.ui

import com.kc.board.net.Saying
import org.junit.Assert.assertEquals
import org.junit.Test

class ReceivedStickersTest {
    private fun shown(key: String, name: String = "阿明") = Saying(1, null, name, key)

    @Test fun latestFirstOnceEachAndNoMoreThanTwentyFour() {
        val table = TableSayings()
        for (i in 1..30) table.hear(shown("k$i"))
        table.hear(shown("k10"))
        assertEquals(24, table.muted.received.size)
        assertEquals(listOf("k10", "k30", "k29"), table.muted.received.take(3))
        assertEquals(1, table.muted.received.count { it == "k10" })
    }

    @Test fun neitherOnesOwnNorAMutedPersonsAreKept() {
        val table = TableSayings()
        table.hear(shown("mine"), own = true)
        table.muted.names += "吵闹的人"
        table.hear(shown("a", "吵闹的人"))
        table.muted.all = true
        table.hear(shown("b"))
        assertEquals(emptyList<String>(), table.muted.received.toList())
        // One's own is shown all the same.
        assertEquals(listOf("mine"), table.shown.map { it.saying.picture })
    }
}
