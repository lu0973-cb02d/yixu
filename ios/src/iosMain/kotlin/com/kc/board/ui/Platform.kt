package com.kc.board.ui

import android.graphics.Paint
import androidx.compose.ui.Modifier
import kotlin.random.Random
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.value
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.TextLine
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

// The iPhone's version of the Android app's Platform.kt, plus the few JVM names the shared screens use.

/** Unpredictable numbers for shuffling cards. */
internal fun secureRandom(): Random = object : Random() {
    override fun nextBits(bitCount: Int): Int = if (bitCount == 0) 0 else memScoped {
        val word = alloc<IntVar>()
        check(SecRandomCopyBytes(kSecRandomDefault, 4u, word.ptr) == 0) { "no secure random numbers" }
        word.value ushr (32 - bitCount)
    }
}

/** iPhone keyboards have no hide key that arrives as Back. */
internal fun Modifier.dropsKeyboardOnItsHideKey(@Suppress("UNUSED_PARAMETER") watch: SheetCloseWatch): Modifier = this

internal object System {
    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()
}

internal object Math {
    const val PI = kotlin.math.PI
    fun toDegrees(radians: Double) = radians * 180 / PI
    fun toRadians(degrees: Double) = degrees * PI / 180
}

/** Android's Canvas.drawText: [y] is the baseline, [x] depends on the paint's alignment. */
internal fun Canvas.drawText(text: String, x: Float, y: Float, paint: Paint) {
    val line = TextLine.make(text, paint.font(text))
    val left = when (paint.textAlign) {
        Paint.Align.LEFT -> x
        Paint.Align.CENTER -> x - line.width / 2
        Paint.Align.RIGHT -> x - line.width
    }
    drawTextLine(line, left, y, org.jetbrains.skia.Paint().apply { color = paint.color; isAntiAlias = true })
}
