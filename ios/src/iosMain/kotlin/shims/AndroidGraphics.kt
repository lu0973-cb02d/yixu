@file:Suppress("PackageDirectoryMismatch")
package android.graphics

import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle

/** A face asked for by kind; the real font is picked per text, because iPhone's Latin faces hold no Chinese. */
class Typeface private constructor(internal val serif: Boolean, internal val bold: Boolean) {
    companion object {
        const val NORMAL = 0
        const val BOLD = 1
        val DEFAULT = Typeface(serif = false, bold = false)
        val DEFAULT_BOLD = Typeface(serif = false, bold = true)
        val SERIF = Typeface(serif = true, bold = false)
        fun create(family: String?, style: Int) = Typeface(family == "serif", style and BOLD != 0)
        fun create(base: Typeface?, style: Int) = Typeface(base?.serif == true, style and BOLD != 0)
    }

    private val style get() = if (bold) FontStyle.BOLD else FontStyle.NORMAL
    private val latin by lazy { named(if (serif) listOf("Times New Roman", "Georgia") else listOf("Helvetica Neue", "Helvetica")) }
    private val chinese by lazy { named(if (serif) listOf("Songti SC", "STSongti-SC", "Kaiti SC", "PingFang SC") else listOf("PingFang SC")) }
    private val others = HashMap<Int, org.jetbrains.skia.Typeface?>()

    private fun named(families: List<String>) = families.firstNotNullOfOrNull { FontMgr.default.matchFamilyStyle(it, style) }

    /** The font that can draw all of [text], else the system's own choice for its first character without a glyph. */
    internal fun resolve(text: String): org.jetbrains.skia.Typeface? {
        fun holds(face: org.jetbrains.skia.Typeface?) = face != null && text.all { it == ' ' || face.getUTF32Glyph(it.code) != 0.toShort() }
        if (holds(latin)) return latin
        if (holds(chinese)) return chinese
        val odd = text.firstOrNull { it.code > 0x7f } ?: return latin ?: chinese
        return others.getOrPut(odd.code) { FontMgr.default.matchFamilyStyleCharacter(null, style, arrayOf("zh-Hans"), odd.code) } ?: chinese ?: latin
    }
}

/** The few text settings the boards and cards use. */
class Paint(@Suppress("UNUSED_PARAMETER") flags: Int = 0) {
    enum class Align { LEFT, CENTER, RIGHT }
    var textAlign = Align.LEFT
    var color = 0xFF000000.toInt()
    var textSize = 12f
    var textSkewX = 0f
    var typeface: Typeface? = Typeface.DEFAULT
    var alpha = 255
    var colorFilter: ColorMatrixColorFilter? = null

    internal fun font(text: String) = Font((typeface ?: Typeface.DEFAULT).resolve(text), textSize).apply { skewX = textSkewX; isSubpixel = true }
    // Android measures its default face here whatever the text is; a Chinese face gives the same visual centre.
    private val metrics get() = font("国").metrics
    fun ascent(): Float = metrics.ascent
    fun descent(): Float = metrics.descent

    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
        const val SUBPIXEL_TEXT_FLAG = 128
    }
}
