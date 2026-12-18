@file:Suppress("PackageDirectoryMismatch")
package android.widget

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A short notice over the whole app; the root view draws [shown]. */
class Toast private constructor(private val text: String) {
    fun show() { serial++; shown = text }
    companion object {
        const val LENGTH_SHORT = 0
        var shown by mutableStateOf<String?>(null)
        var serial by mutableStateOf(0)
        fun makeText(@Suppress("UNUSED_PARAMETER") context: Context, text: String, @Suppress("UNUSED_PARAMETER") length: Int) = Toast(text)
    }
}
