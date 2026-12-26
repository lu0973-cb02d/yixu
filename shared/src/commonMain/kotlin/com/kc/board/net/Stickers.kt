package com.kc.board.net

import com.kc.board.shared.image.Gif

/** What a sticker's file is. The names travel. */
enum class PictureKind(val code: String, val type: String) { JPEG("jpg", "image/jpeg"), PNG("png", "image/png"), GIF("gif", "image/gif") }

/** A look at a picture file without unpacking it. */
class PictureLook(val kind: PictureKind, val width: Int, val height: Int)

/**
 * Stickers of one's own: small pictures kept with the account, known everywhere by the hash of their bytes. The app makes a
 * still one as large as it has to be before it sends it; one that moves is taken as it is. Whoever gets one from somebody
 * else, the server first of all, takes nothing but what [look] knows.
 */
object Stickers {
    /** Of one account. */
    const val LIMIT = 60
    const val MAX_BYTES = 500 * 1024
    /** A still sticker is made this large at most, on its longer side. */
    const val STILL_SIDE = 320
    const val MAX_STILL_SIDE = 512

    fun key(bytes: ByteArray): String = buildString(64) {
        for (b in Sha256.digest(bytes)) { val v = b.toInt() and 255; append(HEX[v ushr 4]); append(HEX[v and 15]) }
    }

    fun validKey(key: String): Boolean = key.length == 64 && key.all { it in HEX }

    /** Null for whatever is not a whole picture of a known kind and a sensible size. */
    fun look(bytes: ByteArray): PictureLook? = when {
        bytes.size !in 24..MAX_BYTES -> null
        Gif.looksLike(bytes) -> Gif.read(bytes)?.takeIf { it.end == bytes.size }?.let { PictureLook(PictureKind.GIF, it.width, it.height) }
        bytes[0] == 0xff.toByte() -> Jpeg.size(bytes)?.let { (w, h) -> still(PictureKind.JPEG, w, h) }
        else -> pngSize(bytes)?.let { (w, h) -> still(PictureKind.PNG, w, h) }
    }

    private fun still(kind: PictureKind, w: Int, h: Int) = if (w in 1..MAX_STILL_SIDE && h in 1..MAX_STILL_SIDE) PictureLook(kind, w, h) else null

    private fun pngSize(b: ByteArray): Pair<Int, Int>? {
        for (i in PNG.indices) if (b[i].toInt() and 255 != PNG[i]) return null
        fun u32(at: Int) = b[at].toLong().and(255).shl(24) or b[at + 1].toLong().and(255).shl(16) or b[at + 2].toLong().and(255).shl(8) or b[at + 3].toLong().and(255)
        var at = 8; var size: Pair<Int, Int>? = null; var drawn = false
        while (at + 12 <= b.size) {
            val length = u32(at)
            if (length > b.size - at - 12) return null
            val name = b.decodeToString(at + 4, at + 8)
            if ((size == null) != (name == "IHDR")) return null
            when (name) {
                "IHDR" -> {
                    if (length != 13L) return null
                    val w = u32(at + 8); val h = u32(at + 12)
                    if (w !in 1..65535 || h !in 1..65535) return null
                    size = Pair(w.toInt(), h.toInt())
                }
                "IDAT" -> drawn = true
                "PLTE" -> Unit
                "IEND" -> return size.takeIf { drawn && at + 12 == b.size }
                // Notes, colour tables and the like: small, or left out by whoever made it.
                else -> if (length > 8192 || name[0] in 'A'..'Z') return null
            }
            at += 12 + length.toInt()
        }
        return null
    }

    private const val HEX = "0123456789abcdef"
    private val PNG = intArrayOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
}

/** Reads the frame header of a JPEG file, and that a scan follows it. */
internal object Jpeg {
    /** Width and height of a whole JPEG picture, or null. */
    fun size(jpg: ByteArray): Pair<Int, Int>? {
        val length = jpg.size
        if (length < 8) return null
        fun u(i: Int) = jpg[i].toInt() and 255
        fun u16(i: Int) = u(i) * 256 + u(i + 1)
        if (u16(0) != 0xffd8 || u16(length - 2) != 0xffd9) return null
        // One frame header, then a scan must follow; a header alone is not a picture.
        var framed: Pair<Int, Int>? = null
        var at = 2
        while (at + 3 < length && u(at) == 255) {
            while (at < length && u(at) == 255) at++
            if (at + 2 >= length) return null
            val marker = u(at++)
            // Marks that have no length, and frames of a kind that others would unpack where we read on: a file that says
            // one thing to us and another to them could lead them to a picture of any size.
            if (marker !in 0xc0..0xfe || marker in 0xd0..0xd8 || marker in 0xc3..0xcf && marker != 0xc4 && marker != 0xcc) return null
            val size = u16(at)
            if (size < 2 || at + size > length) return null
            if (marker in setOf(0xc0, 0xc1, 0xc2)) {
                if (framed != null || size < 8) return null
                framed = Pair(u16(at + 5), u16(at + 3))
            }
            if (marker == 0xda) return framed.takeIf { at + size < length - 2 }
            if (marker == 0xd9) return null
            at += size
        }
        return null
    }
}
