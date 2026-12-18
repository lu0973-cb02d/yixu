package com.kc.board.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

// Small things each phone system does its own way; the iPhone app (ios/) has its own version of this file.

/** Unpredictable numbers for shuffling cards. */
internal fun secureRandom(): Random = SecureRandom().asKotlinRandom()

/**
 * A keyboard's own hide key arrives as Back flagged as coming from the soft keyboard: it only drops the keyboard
 * (the focused field is inside the sheet this is put on, so the event passes here first).
 */
internal fun Modifier.dropsKeyboardOnItsHideKey(watch: SheetCloseWatch): Modifier = onPreviewKeyEvent { e ->
    val native = e.nativeKeyEvent
    if (native.keyCode == android.view.KeyEvent.KEYCODE_BACK && native.flags and android.view.KeyEvent.FLAG_SOFT_KEYBOARD != 0) {
        watch.keyboardClosed()
        if (native.action == android.view.KeyEvent.ACTION_UP) watch.dropKeyboard()
        true
    } else false
}
