package com.kc.board.shared.image

/**
 * An animated picture, read and played by this app itself: phones before Android 9 and the iPhone's drawing have no player
 * for it, and this way it moves alike on all of them. [read] walks through the whole file before anything is unpacked and
 * takes nothing that is larger than a sticker has to be, for the bytes come from other people.
 */
class Gif private constructor(
    private val data: ByteArray, val width: Int, val height: Int, private val frames: List<Frame>,
    /** Where the picture ends in the file; what follows there does not belong to it. */
    val end: Int,
    /** Where there are remarks of whoever or whatever made it. */
    private val remarks: List<IntRange>,
) {
    private class Frame(
        val left: Int, val top: Int, val width: Int, val height: Int, val interlaced: Boolean,
        val colors: IntArray, val transparent: Int, val disposal: Int, val delay: Int,
        /** Where its packed points begin: the size of a code, then blocks of up to 255 bytes. */
        val at: Int,
    )

    val count: Int get() = frames.size

    /** The file without remarks and without anything behind its end: only what is to be seen. */
    fun plain(): ByteArray {
        if (remarks.isEmpty() && end == data.size) return data
        val out = ByteArray(end - remarks.sumOf { it.last - it.first + 1 }); var from = 0; var to = 0
        for (remark in remarks + listOf(end until end)) { data.copyInto(out, to, from, remark.first); to += remark.first - from; from = remark.last + 1 }
        return out
    }

    /** One round of all frames, in milliseconds. */
    val duration: Int get() = frames.sumOf { it.delay }

    /** Shows the frames one after the other, round and round. */
    inner class Player {
        /** What there is to see now, row by row as ARGB. */
        val pixels = IntArray(width * height)
        var index = -1
            private set
        private var before: IntArray? = null

        /** Goes on to the next frame and says for how long it is to be seen, in milliseconds. */
        fun next(): Int {
            val last = frames.getOrNull(index)
            index = (index + 1) % frames.size
            when {
                index == 0 -> pixels.fill(0)
                last?.disposal == CLEAR -> for (y in last.top until minOf(last.top + last.height, height)) {
                    val row = y * width
                    if (last.left < width) pixels.fill(0, row + last.left, row + minOf(last.left + last.width, width))
                }
                last?.disposal == RESTORE -> before?.copyInto(pixels)
            }
            val frame = frames[index]
            if (frame.disposal == RESTORE) before = (before ?: IntArray(pixels.size)).also { pixels.copyInto(it) }
            unpack(frame, pixels)
            return frame.delay
        }
    }

    private val prefix = IntArray(CODES)
    private val suffix = ByteArray(CODES)
    private val stack = ByteArray(CODES + 1)

    /** Draws one frame. A damaged one ends early and leaves the rest as it was, as browsers do. */
    private fun unpack(frame: Frame, out: IntArray) {
        val least = data[frame.at].toInt() and 255
        val clear = 1 shl least; val stop = clear + 1
        var size = least + 1; var free = clear + 2; var old = -1; var first = 0
        var at = frame.at + 1; var block = 0; var bits = 0; var have = 0
        var x = 0; var y = 0; var pass = if (frame.interlaced) 0 else 3; var step = if (frame.interlaced) 8 else 1
        while (true) {
            while (have < size) {
                if (block == 0) { block = if (at < data.size) data[at++].toInt() and 255 else 0; if (block == 0) return }
                if (at >= data.size) return
                bits = bits or ((data[at++].toInt() and 255) shl have); have += 8; block--
            }
            val code = bits and ((1 shl size) - 1)
            bits = bits ushr size; have -= size
            if (code == stop) return
            if (code == clear) { size = least + 1; free = clear + 2; old = -1; continue }
            var depth = 0; var c = code
            if (old < 0) { if (code > clear) return }
            else if (code >= free) { if (code > free) return; stack[depth++] = first.toByte(); c = old }
            while (c > clear) { stack[depth++] = suffix[c]; c = prefix[c] }
            first = c; stack[depth++] = c.toByte()
            if (old >= 0 && free < CODES) {
                prefix[free] = old; suffix[free] = first.toByte(); free++
                if (free == 1 shl size && size < 12) size++
            }
            old = code
            while (depth > 0) {
                val color = stack[--depth].toInt() and 255
                val toX = frame.left + x; val toY = frame.top + y
                if (color != frame.transparent && color < frame.colors.size && toX < width && toY < height) out[toY * width + toX] = frame.colors[color]
                if (++x < frame.width) continue
                x = 0; y += step
                // Interlaced rows come every eighth from 0, every eighth from 4, every fourth from 2 and every second from 1.
                while (y >= frame.height && pass < 3) { pass++; y = 8 shr pass; step = 16 shr pass }
                if (y >= frame.height) return
            }
        }
    }

    companion object {
        private const val CODES = 4096
        private const val CLEAR = 2
        private const val RESTORE = 3
        const val MAX_SIDE = 800
        const val MAX_POINTS = 640 * 640
        const val MAX_FRAMES = 1000

        fun looksLike(bytes: ByteArray): Boolean = bytes.size > 13 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte() && (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) && bytes[5] == 'a'.code.toByte()

        /** Its width and height as the file has them, whether or not that is too large; null for something else. */
        fun size(bytes: ByteArray): Pair<Int, Int>? = if (!looksLike(bytes)) null else Pair(word(bytes, 6), word(bytes, 8))

        /** Whether it has more than one frame, however large it is: [read] takes none that is too large. */
        fun moves(bytes: ByteArray): Boolean {
            if (!looksLike(bytes)) return false
            fun u(i: Int) = bytes[i].toInt() and 255
            fun colors(flags: Int) = if (flags and 0x80 != 0) 3 * (2 shl (flags and 7)) else 0
            var at = 13 + colors(u(10)); var frames = 0
            fun skip() { while (at < bytes.size) { val n = u(at++); if (n == 0) return; at += n } }
            while (at < bytes.size) when (u(at++)) {
                0x21 -> { at++; skip() }
                0x2C -> { if (at + 9 >= bytes.size) return false; if (++frames == 2) return true; at += 10 + colors(u(at + 8)); skip() }
                0 -> Unit
                else -> return false
            }
            return false
        }

        private fun word(b: ByteArray, at: Int) = (b[at].toInt() and 255) or ((b[at + 1].toInt() and 255) shl 8)

        /** Null for anything but a whole GIF of a sensible size. */
        fun read(bytes: ByteArray): Gif? {
            if (!looksLike(bytes)) return null
            val width = word(bytes, 6); val height = word(bytes, 8)
            if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || width * height > MAX_POINTS) return null
            var at = 13
            fun u(i: Int) = bytes[i].toInt() and 255
            fun colors(flags: Int): IntArray? {
                val n = 2 shl (flags and 7)
                if (at + 3 * n > bytes.size) return null
                return IntArray(n) { i -> (255 shl 24) or (u(at + 3 * i) shl 16) or (u(at + 3 * i + 1) shl 8) or u(at + 3 * i + 2) }.also { at += 3 * n }
            }
            /** Past the blocks at [at] and the empty one that closes them; false where the file breaks off. */
            fun skip(): Boolean {
                while (at < bytes.size) { val n = u(at++); if (n == 0) return true; at += n }
                return false
            }
            val common = if (u(10) and 0x80 != 0) colors(u(10)) ?: return null else null
            val frames = ArrayList<Frame>(); val remarks = ArrayList<IntRange>()
            var transparent = -1; var disposal = 0; var delay = 0
            while (at < bytes.size) when (u(at++)) {
                0x21 -> {
                    if (at >= bytes.size) return null
                    val start = at - 1; val kind = u(at++)
                    if (kind == 0xF9 && at + 5 < bytes.size && u(at) == 4) {
                        val flags = u(at + 1)
                        disposal = flags shr 2 and 7; transparent = if (flags and 1 != 0) u(at + 4) else -1; delay = word(bytes, at + 2)
                    }
                    // Of what programs note for themselves only the one that has it go round and round is for the reader.
                    val round = kind == 0xFF && at + 11 < bytes.size && u(at) == 11 && bytes.decodeToString(at + 1, at + 12).let { it == "NETSCAPE2.0" || it == "ANIMEXTS1.0" }
                    if (!skip()) return null
                    if (kind == 0xFE || kind == 0xFF && !round) remarks += start until at
                }
                0x2C -> {
                    if (at + 9 >= bytes.size || frames.size == MAX_FRAMES) return null
                    val left = word(bytes, at); val top = word(bytes, at + 2); val w = word(bytes, at + 4); val h = word(bytes, at + 6); val flags = u(at + 8)
                    at += 9
                    if (w !in 1..MAX_SIDE || h !in 1..MAX_SIDE || w * h > MAX_POINTS) return null
                    val own = if (flags and 0x80 != 0) colors(flags) ?: return null else common ?: return null
                    if (at >= bytes.size || u(at) !in 1..8) return null
                    // Browsers show a frame that asks for no time at all, or next to none, for a tenth of a second.
                    frames += Frame(left, top, w, h, flags and 0x40 != 0, own, transparent, disposal, if (delay <= 1) 100 else delay * 10, at)
                    at++
                    if (!skip()) return null
                    transparent = -1; disposal = 0; delay = 0
                }
                0x3B -> return if (frames.isEmpty()) null else Gif(bytes, width, height, frames, at, remarks)
                // Some programs leave a stray empty block between frames.
                0 -> Unit
                else -> return null
            }
            // Without the mark at its end, as some programs write them.
            return if (frames.isEmpty()) null else Gif(bytes, width, height, frames, bytes.size, remarks)
        }
    }
}
