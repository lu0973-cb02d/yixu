package com.kc.board.shared.qr

/**
 * A minimal QR code encoder: byte mode, error correction level M, versions 1–10 (up to 213 bytes),
 * which is what room invitations need. The web client draws it; the app keeps using ZXing, and the
 * app's unit tests check this encoder module for module against ZXing.
 *
 * Follows ISO/IEC 18004 in the layout popularised by Nayuki's reference implementation.
 */
class QrCode private constructor(val version: Int, val mask: Int, private val modules: Array<BooleanArray>) {
    val size: Int get() = modules.size

    /** True when the module at column [x], row [y] is dark. */
    fun dark(x: Int, y: Int): Boolean = modules[y][x]

    companion object {
        const val MAX_VERSION = 10
        // Level M, index = version.
        private val ECC_PER_BLOCK = intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26)
        private val BLOCKS = intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5)
        private const val FORMAT_M = 0

        /** Encodes [text] as UTF-8; [forceMask] (0–7) skips the penalty choice (for tests). */
        fun encode(text: String, forceMask: Int = -1): QrCode = encodeBytes(text.encodeToByteArray(), forceMask)

        fun encodeBytes(data: ByteArray, forceMask: Int = -1): QrCode {
            require(forceMask in -1..7)
            val version = (1..MAX_VERSION).firstOrNull { v -> 4 + countBits(v) + data.size * 8 <= dataCodewords(v) * 8 }
                ?: throw IllegalArgumentException("QR 内容过长")
            val bits = BitBuffer()
            bits.append(4, 4)
            bits.append(data.size, countBits(version))
            data.forEach { bits.append(it.toInt() and 0xFF, 8) }
            val capacity = dataCodewords(version) * 8
            bits.append(0, minOf(4, capacity - bits.size))
            bits.append(0, (8 - bits.size % 8) % 8)
            var pad = 0xEC
            while (bits.size < capacity) { bits.append(pad, 8); pad = pad xor 0xEC xor 0x11 }
            val codewords = ByteArray(bits.size / 8) { i -> (0 until 8).fold(0) { acc, j -> acc shl 1 or bits[i * 8 + j] }.toByte() }

            val grid = Grid(version)
            grid.drawFunctionPatterns()
            grid.drawCodewords(withEcc(codewords, version))
            val mask = if (forceMask >= 0) forceMask else (0..7).minBy { m ->
                grid.applyMask(m); grid.drawFormat(m)
                grid.penalty().also { grid.applyMask(m) }
            }
            grid.applyMask(mask)
            grid.drawFormat(mask)
            return QrCode(version, mask, grid.modules)
        }

        private fun countBits(version: Int) = if (version <= 9) 8 else 16

        private fun rawModules(version: Int): Int {
            var result = (16 * version + 128) * version + 64
            if (version >= 2) {
                val align = version / 7 + 2
                result -= (25 * align - 10) * align - 55
                if (version >= 7) result -= 36
            }
            return result
        }

        private fun dataCodewords(version: Int) = rawModules(version) / 8 - ECC_PER_BLOCK[version] * BLOCKS[version]

        private fun withEcc(data: ByteArray, version: Int): ByteArray {
            val blockCount = BLOCKS[version]
            val eccLen = ECC_PER_BLOCK[version]
            val raw = rawModules(version) / 8
            val shortBlocks = blockCount - raw % blockCount
            val shortLen = raw / blockCount
            val divisor = rsDivisor(eccLen)
            var k = 0
            val blocks = List(blockCount) { i ->
                val dat = data.copyOfRange(k, k + shortLen - eccLen + if (i < shortBlocks) 0 else 1)
                k += dat.size
                val block = dat.copyOf(shortLen + 1)
                rsRemainder(dat, divisor).copyInto(block, block.size - eccLen)
                block
            }
            val result = ByteArray(raw)
            var n = 0
            for (i in blocks[0].indices) for (j in blocks.indices) {
                if (i != shortLen - eccLen || j >= shortBlocks) result[n++] = blocks[j][i]
            }
            return result
        }

        private fun rsMultiply(x: Int, y: Int): Int {
            var z = 0
            for (i in 7 downTo 0) {
                z = (z shl 1) xor ((z ushr 7) * 0x11D)
                z = z xor (((y ushr i) and 1) * x)
            }
            return z
        }

        private fun rsDivisor(degree: Int): IntArray {
            val result = IntArray(degree)
            result[degree - 1] = 1
            var root = 1
            repeat(degree) {
                for (j in result.indices) {
                    result[j] = rsMultiply(result[j], root)
                    if (j + 1 < result.size) result[j] = result[j] xor result[j + 1]
                }
                root = rsMultiply(root, 2)
            }
            return result
        }

        private fun rsRemainder(data: ByteArray, divisor: IntArray): ByteArray {
            val result = IntArray(divisor.size)
            for (b in data) {
                val factor = (b.toInt() and 0xFF) xor result[0]
                result.copyInto(result, 0, 1)
                result[result.size - 1] = 0
                for (i in result.indices) result[i] = result[i] xor rsMultiply(divisor[i], factor)
            }
            return ByteArray(result.size) { result[it].toByte() }
        }
    }

    private class BitBuffer {
        private val bits = ArrayList<Int>()
        val size get() = bits.size
        operator fun get(i: Int) = bits[i]
        fun append(value: Int, length: Int) { for (i in length - 1 downTo 0) bits += (value ushr i) and 1 }
    }

    private class Grid(val version: Int) {
        val size = version * 4 + 17
        val modules = Array(size) { BooleanArray(size) }
        private val function = Array(size) { BooleanArray(size) }

        private fun set(x: Int, y: Int, dark: Boolean) { modules[y][x] = dark; function[y][x] = true }

        fun drawFunctionPatterns() {
            for (i in 0 until size) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
            finder(3, 3); finder(size - 4, 3); finder(3, size - 4)
            val align = alignmentPositions()
            val last = align.size - 1
            for (i in align.indices) for (j in align.indices) {
                if (i == 0 && j == 0 || i == 0 && j == last || i == last && j == 0) continue
                for (dy in -2..2) for (dx in -2..2) set(align[i] + dx, align[j] + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
            }
            drawFormat(0)
            if (version >= 7) {
                var rem = version
                repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
                val bits = version shl 12 or rem
                for (i in 0 until 18) {
                    val bit = (bits ushr i) and 1 == 1
                    val a = size - 11 + i % 3
                    val b = i / 3
                    set(a, b, bit); set(b, a, bit)
                }
            }
        }

        private fun finder(cx: Int, cy: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = cx + dx; val y = cy + dy
                if (x in 0 until size && y in 0 until size) {
                    val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    set(x, y, d != 2 && d != 4)
                }
            }
        }

        private fun alignmentPositions(): IntArray {
            if (version == 1) return IntArray(0)
            val count = version / 7 + 2
            val step = (version * 8 + count * 3 + 5) / (count * 4 - 4) * 2
            val result = IntArray(count)
            result[0] = 6
            var pos = size - 7
            for (i in count - 1 downTo 1) { result[i] = pos; pos -= step }
            return result
        }

        fun drawFormat(mask: Int) {
            val data = FORMAT_M shl 3 or mask
            var rem = data
            repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
            val bits = (data shl 10 or rem) xor 0x5412
            fun bit(i: Int) = (bits ushr i) and 1 == 1
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
            for (i in 9 until 15) set(14 - i, 8, bit(i))
            for (i in 0 until 8) set(size - 1 - i, 8, bit(i))
            for (i in 8 until 15) set(8, size - 15 + i, bit(i))
            set(8, size - 8, true)
        }

        fun drawCodewords(data: ByteArray) {
            var i = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) for (j in 0..1) {
                    val x = right - j
                    val upward = (right + 1) and 2 == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!function[y][x] && i < data.size * 8) {
                        modules[y][x] = (data[i ushr 3].toInt() ushr (7 - (i and 7))) and 1 == 1
                        i++
                    }
                }
                right -= 2
            }
        }

        fun applyMask(mask: Int) {
            for (y in 0 until size) for (x in 0 until size) {
                if (function[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> x * y % 2 + x * y % 3 == 0
                    6 -> (x * y % 2 + x * y % 3) % 2 == 0
                    else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                }
                if (invert) modules[y][x] = !modules[y][x]
            }
        }

        fun penalty(): Int {
            var result = 0
            fun line(get: (Int) -> Boolean) {
                var run = 1
                for (i in 1 until size) {
                    if (get(i) == get(i - 1)) run++ else { if (run >= 5) result += run - 2; run = 1 }
                }
                if (run >= 5) result += run - 2
                for (i in 0..size - 11) {
                    val p = (0 until 11).map { get(i + it) }
                    val core = p[4] && !p[5] && p[6] && p[7] && p[8] && !p[9] && p[10]
                    val core2 = p[0] && !p[1] && p[2] && p[3] && p[4] && !p[5] && p[6]
                    if (core && !p[0] && !p[1] && !p[2] && !p[3]) result += 40
                    if (core2 && !p[7] && !p[8] && !p[9] && !p[10]) result += 40
                }
            }
            for (y in 0 until size) line { modules[y][it] }
            for (x in 0 until size) line { modules[it][x] }
            for (y in 0 until size - 1) for (x in 0 until size - 1) {
                val c = modules[y][x]
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) result += 3
            }
            val dark = modules.sumOf { row -> row.count { it } }
            val total = size * size
            result += ((kotlin.math.abs(dark * 20 - total * 10) + total - 1) / total - 1) * 10
            return result
        }
    }
}
