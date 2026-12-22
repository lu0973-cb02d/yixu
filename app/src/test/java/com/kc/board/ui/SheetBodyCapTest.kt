package com.kc.board.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetBodyCapTest {
    // A 1080x2400 phone: 128px status bar, 63px navigation bar, 126px drag handle, 63px of air.
    private val max = sheetBodyMax(2400, 128, 63, 126, 63)
    private fun cap(keyboard: Int) = sheetBodyCap(max, keyboard, navigation = 63, floor = 420, available = 2273)

    @Test fun aTallSheetKeepsItsTopEdgeWhileTheKeyboardMoves() {
        for (keyboard in 0..1000) {
            val covered = maxOf(keyboard, 63)
            assertEquals("keyboard $keyboard", 2400 - 128 - 63, 126 + cap(keyboard) + covered)
        }
    }

    @Test fun theTallestSheetStaysClearOfTheStatusBarWhateverTheNavigationBar() {
        for (window in listOf(1280, 1920, 2400, 3200)) for (status in listOf(0, 63, 128, 180)) for (navigation in listOf(0, 48, 63, 126, 168)) {
            val top = window - (126 + sheetBodyMax(window, status, navigation, 126, 63) + navigation)
            assertTrue("window $window status $status navigation $navigation top $top", top >= status + 63)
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
