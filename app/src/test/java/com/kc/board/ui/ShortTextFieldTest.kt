package com.kc.board.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class ShortTextFieldTest {
    private val limit = { text: String -> text.take(8) }

    @Test fun anUnfinishedWordIsLeftAlone() {
        val letters = TextFieldValue("周五 wan shang da pai", TextRange(20), TextRange(3, 20))
        assertEquals(letters, shortened(letters, limit))
    }

    @Test fun aFinishedOneIsCutAndTheCursorStaysInside() {
        assertEquals(TextFieldValue("周五晚上打牌不见", TextRange(8)), shortened(TextFieldValue("周五晚上打牌不见不散", TextRange(10)), limit))
        assertEquals(TextFieldValue("周五晚上打牌不见", TextRange(2)), shortened(TextFieldValue("周五晚上打牌不见不散", TextRange(2)), limit))
        val short = TextFieldValue("周五", TextRange(1))
        assertEquals(short, shortened(short, limit))
    }
}
