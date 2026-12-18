package com.kc.board.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SheetBodyCapTest {
    // A 1080x2400 phone: 128px status bar, 63px navigation bar, 127px drag handle.
    private val max = 2082
    private fun cap(keyboard: Int) = sheetBodyCap(max, keyboard, navigation = 63, floor = 420, available = 2273)

    @Test fun aTallSheetKeepsItsTopEdgeWhileTheKeyboardMoves() {
        for (keyboard in 0..1000) {
            val covered = maxOf(keyboard, 63)
            assertEquals("keyboard $keyboard", 2400 - 128, 127 + cap(keyboard) + covered)
        }
    }

    @Test fun aKeyboardLowerThanTheNavigationBarTakesNothing() {
        assertEquals(max, cap(0))
        assertEquals(max, cap(63))
    }

    @Test fun aShortWindowKeepsAUsableBody() {
        assertEquals(420, sheetBodyCap(900, 700, 63, 420, 1000))
        assertEquals(300, sheetBodyCap(900, 700, 63, 420, 300))
        assertEquals(300, sheetBodyCap(300, 700, 63, 420, 1000))
    }
}
