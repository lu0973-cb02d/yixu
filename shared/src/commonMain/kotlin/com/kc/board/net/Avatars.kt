package com.kc.board.net

/** Accept small JPEG portraits only. Check dimensions before sending them to an image decoder. */
object Avatars {
    const val MAX_TEXT = 10925
    private const val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val hex = "0123456789abcdef"

    fun valid(value: String): Boolean {
        if (value.length == 2 && value[0] == 'p' && value[1] in '0'..'7') return true
        if (!value.startsWith('j') || value.length !in 9..MAX_TEXT || (value.length - 1) % 4 != 0) return false
        val base = value.substring(1)
        val padding = when { base.endsWith("==") -> 2; base.endsWith("=") -> 1; else -> 0 }
        val length = base.length * 3 / 4 - padding
        if (length !in 8..8192) return false
        val jpg = ByteArray(length)
        var written = 0
        for (i in base.indices step 4) {
            var bits = 0
            for (j in 0..3) {
                val pos = i + j
                val digit = if (pos >= base.length - padding && base[pos] == '=') 0 else alphabet.indexOf(base[pos])
                if (digit < 0) return false
                bits = bits * 64 + digit
            }
            for (shift in listOf(16, 8, 0)) if (written < length) jpg[written++] = (bits shr shift).toByte()
        }
        val (width, height) = Jpeg.size(jpg) ?: return false
        return width in 1..64 && height in 1..64
    }

    fun key(value: String): String {
        if (!value.startsWith('j')) return value
        val digest = Sha256.digest(value.encodeToByteArray())
        return buildString(65) {
            append('h')
            for (b in digest) { val valueByte = b.toInt() and 255; append(hex[valueByte ushr 4]); append(hex[valueByte and 15]) }
        }
    }
}
