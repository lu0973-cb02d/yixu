@file:Suppress("PackageDirectoryMismatch")
package android.graphics

import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode

// Pictures for the photo editor: the few calls it makes on Android's bitmaps, drawn by Skia as on Android.

class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun width() = right - left
    fun height() = bottom - top
    internal fun skia() = org.jetbrains.skia.Rect.makeLTRB(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

/** Only quarter turns are used. */
class Matrix {
    internal var degrees = 0f
    fun setRotate(value: Float) { degrees = value }
    fun postRotate(value: Float): Boolean { degrees += value; return true }
}

class Bitmap internal constructor(internal val skia: org.jetbrains.skia.Bitmap) {
    enum class Config { ARGB_8888 }
    val width get() = skia.width
    val height get() = skia.height
    internal fun image(): Image = Image.makeFromBitmap(skia)
    /** Skia frees the pixels by itself. */
    fun recycle() {}

    /** The whole picture as 0xAARRGGBB; the editor never asks for a part. */
    fun getPixels(out: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        require(offset == 0 && stride == w && x == 0 && y == 0 && w == width && h == height)
        val bytes = checkNotNull(skia.readPixels(form(w, h), w * 4, 0, 0))
        for (i in 0 until w * h) out[i] = (bytes[i * 4].toInt() and 255) or (bytes[i * 4 + 1].toInt() and 255 shl 8) or
            (bytes[i * 4 + 2].toInt() and 255 shl 16) or (bytes[i * 4 + 3].toInt() and 255 shl 24)
    }
    fun setPixels(from: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        require(offset == 0 && stride == w && x == 0 && y == 0 && w == width && h == height)
        val bytes = ByteArray(w * h * 4)
        for (i in 0 until w * h) repeat(4) { bytes[i * 4 + it] = (from[i] ushr (it * 8)).toByte() }
        val picture = Image.makeRaster(form(w, h), bytes, w * 4)
        org.jetbrains.skia.Canvas(skia).apply { clear(0); drawImage(picture, 0f, 0f) }
        skia.notifyPixelsChanged()
    }

    companion object {
        private fun form(w: Int, h: Int) = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        fun createBitmap(w: Int, h: Int, @Suppress("UNUSED_PARAMETER") config: Config): Bitmap =
            Bitmap(org.jetbrains.skia.Bitmap().apply { allocN32Pixels(w, h); erase(0) })
        fun createBitmap(from: Bitmap, x: Int, y: Int, w: Int, h: Int, matrix: Matrix, @Suppress("UNUSED_PARAMETER") filter: Boolean): Bitmap {
            require(x == 0 && y == 0 && w == from.width && h == from.height)
            val turns = ((matrix.degrees / 90f).toInt() % 4 + 4) % 4
            val out = if (turns % 2 == 0) createBitmap(w, h, Config.ARGB_8888) else createBitmap(h, w, Config.ARGB_8888)
            org.jetbrains.skia.Canvas(out.skia).apply {
                translate(out.width / 2f, out.height / 2f); rotate(turns * 90f); translate(-w / 2f, -h / 2f)
                drawImage(from.image(), 0f, 0f)
            }
            out.skia.notifyPixelsChanged()
            return out
        }
        fun createScaledBitmap(from: Bitmap, w: Int, h: Int, @Suppress("UNUSED_PARAMETER") filter: Boolean): Bitmap =
            createBitmap(w, h, Config.ARGB_8888).also { Canvas(it).drawBitmap(from, Rect(0, 0, from.width, from.height), Rect(0, 0, w, h), Paint()) }
    }
}

class Canvas(private val target: Bitmap) {
    private val skia = org.jetbrains.skia.Canvas(target.skia)
    fun drawColor(color: Int) { skia.clear(color); target.skia.notifyPixelsChanged() }
    fun drawBitmap(from: Bitmap, source: Rect, place: Rect, paint: Paint) {
        val brush = org.jetbrains.skia.Paint().apply { alpha = paint.alpha; colorFilter = paint.colorFilter?.skia }
        skia.drawImageRect(from.image(), source.skia(), place.skia(), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), brush, true)
        target.skia.notifyPixelsChanged()
    }
}

/** Four rows of five, colours and offsets counted 0 to 255, as on Android. */
class ColorMatrix(internal val values: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)) {
    fun setSaturation(s: Float) {
        val r = .213f * (1 - s); val g = .715f * (1 - s); val b = .072f * (1 - s)
        floatArrayOf(r + s, g, b, 0f, 0f, r, g + s, b, 0f, 0f, r, g, b + s, 0f, 0f, 0f, 0f, 0f, 1f, 0f).copyInto(values)
    }
    /** Applies [after] to what this one gives. */
    fun postConcat(after: ColorMatrix) {
        val out = FloatArray(20)
        for (row in 0 until 4) for (col in 0 until 5) {
            var sum = if (col == 4) after.values[row * 5 + 4] else 0f
            for (k in 0 until 4) sum += after.values[row * 5 + k] * values[k * 5 + col]
            out[row * 5 + col] = sum
        }
        out.copyInto(values)
    }
}

class ColorMatrixColorFilter(matrix: ColorMatrix) {
    /** Skia counts the offsets 0 to 1. */
    internal val skia = ColorFilter.makeMatrix(org.jetbrains.skia.ColorMatrix(*FloatArray(20) { if (it % 5 == 4) matrix.values[it] / 255f else matrix.values[it] }))
}
