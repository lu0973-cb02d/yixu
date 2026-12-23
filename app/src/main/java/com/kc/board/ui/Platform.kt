package com.kc.board.ui

import androidx.compose.ui.input.key.onPreviewKeyEvent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType

// Small things each phone system does its own way; the iPhone app (ios/) has its own version of this file.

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

/** How a page glides on after a flick; null is Android's own way. */
@Composable
internal fun glide(): FlingBehavior? = null

/** The lettering of the whole app, and of its serif headings. */
internal val appFont: FontFamily = FontFamily.Default
internal val appSerif: FontFamily = FontFamily.Serif

/** Digits and a minus sign. */
internal val signedNumberKeys = KeyboardOptions(keyboardType = KeyboardType.Number)

/** Puts [content] on the clipboard; [label] is the name Android shows for it. False when there is no clipboard. */
internal fun copyText(context: Context, label: String, content: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, content))
    return true
}

/** The text on the clipboard, or null when it holds none. */
internal fun clipboardText(context: Context): String? =
    context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

/** Opens the system's share sheet; false when nothing on this phone can share text. */
internal fun shareText(context: Context, title: String, text: String): Boolean = runCatching {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), title))
}.isSuccess

/** App version and system, for the connection details a player can copy. */
internal fun appAndSystem(context: Context): String {
    @Suppress("DEPRECATION")
    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    return "弈叙 $version · Android API ${android.os.Build.VERSION.SDK_INT}"
}

/** A `kboard://room/…` link opened from outside the app. */
internal fun RoomInviteInbox.receive(intent: Intent?) {
    if (intent?.action == Intent.ACTION_VIEW) receive(intent.dataString)
}
