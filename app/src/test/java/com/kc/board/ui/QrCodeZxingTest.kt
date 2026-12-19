package com.kc.board.ui

import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.kc.board.shared.qr.QrCode
import org.junit.Assert.assertEquals
import org.junit.Test

/** The web client's QR encoder (shared) against ZXing, which the app already ships. */
class QrCodeZxingTest {
    private fun matrix(qr: QrCode) = BitMatrix(qr.size).also { m ->
        for (y in 0 until qr.size) for (x in 0 until qr.size) if (qr.dark(x, y)) m.set(x, y)
    }

    private val samples = buildList {
        add("1")
        add("kboard://room/1234/net/0123456789abcd")
        add("https://kboard.example.com:8443/#join=1234.net.0123456789abcd")
        for (n in listOf(5, 13, 14, 15, 26, 27, 41, 42, 43, 61, 62, 63, 83, 84, 85, 105, 106, 121, 122, 151, 152, 179, 180, 212, 213))
            add((0 until n).map { "abcdefghijklmnopqrstuvwxyz0123456789:/.#?=&-_"[(it * 7 + n) % 45] }.joinToString(""))
    }

    @Test
    fun sameModulesAsZxingWithTheSameMask() {
        // ZXing picks numeric or alphanumeric mode for such text; only byte-mode text can match module for module.
        for (text in samples.filter { s -> s.any { it in 'a'..'z' } }) {
            val z = Encoder.encode(text, ErrorCorrectionLevel.M)
            val mine = QrCode.encode(text, forceMask = z.maskPattern)
            assertEquals("version for ${text.length} bytes", z.version.versionNumber, mine.version)
            val zm = z.matrix
            for (y in 0 until mine.size) for (x in 0 until mine.size)
                assertEquals("module $x,$y for ${text.length} bytes", zm.get(x, y).toInt() == 1, mine.dark(x, y))
        }
    }

    @Test
    fun zxingDecodesEveryMaskAndUtf8() {
        val texts = samples + "弈叙 · 房间 1234"
        for (text in texts) {
            for (mask in -1..7) {
                val qr = QrCode.encode(text, forceMask = mask)
                val bytes = Decoder().decode(matrix(qr)).rawBytes
                assertEquals(text, String(Decoder().decode(matrix(qr), mapOf(com.google.zxing.DecodeHintType.CHARACTER_SET to "UTF-8")).text.toByteArray()))
                check(bytes.isNotEmpty())
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun tooLongIsRefused() { QrCode.encode("x".repeat(214)) }
}
