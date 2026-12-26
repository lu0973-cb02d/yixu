package com.kc.board.net

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is taken for a sticker, from the files that Java writes. */
class StickersTest {
    private fun file(kind: String, w: Int, h: Int, alpha: Boolean = false): ByteArray {
        val r = Random(w * 1000 + h)
        val image = BufferedImage(w, h, if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply { repeat(20) { color = Color(r.nextInt(0x1000000)); fillOval(r.nextInt(w), r.nextInt(h), w / 2 + 1, h / 2 + 1) }; dispose() }
        return ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, kind, it)) }.toByteArray()
    }

    @Test fun picturesOfTheKnownKinds() {
        for ((name, kind) in listOf("jpg" to PictureKind.JPEG, "png" to PictureKind.PNG, "gif" to PictureKind.GIF)) for ((w, h) in listOf(320 to 200, 40 to 320, 9 to 9)) {
            val look = assertNotNull(Stickers.look(file(name, w, h)), "$name $w x $h")
            assertEquals(Triple(kind, w, h), Triple(look.kind, look.width, look.height))
        }
        assertEquals(PictureKind.PNG, Stickers.look(file("png", 100, 100, alpha = true))?.kind)
        // Moving ones may be larger than what the app makes itself; nothing else has to be.
        assertNotNull(Stickers.look(file("gif", 640, 480))); assertNull(Stickers.look(file("jpg", 640, 480))); assertNull(Stickers.look(file("png", 200, 513)))
        assertNull(Stickers.look(file("bmp", 64, 64))); assertNull(Stickers.look(ByteArray(0))); assertNull(Stickers.look("<svg xmlns='http://www.w3.org/2000/svg'/>".encodeToByteArray()))
    }

    @Test fun onlyWholeFilesAndNothingBehindThem() {
        for (name in listOf("jpg", "png", "gif")) {
            val good = file(name, 120, 80)
            assertNull(Stickers.look(good + 1), "$name with something behind it"); assertNull(Stickers.look(good.copyOf(good.size / 2)), "half a $name")
            assertNull(Stickers.look(good.copyOf().also { it[0] = 0 }))
        }
        assertNull(Stickers.look(file("gif", 60, 60).let { it.copyOf(it.size - 1) + ByteArray(Stickers.MAX_BYTES) { 0 } + 0x3b }), "too many bytes")
        // Garbage is refused, not tripped over.
        val r = Random(5)
        for (name in listOf("jpg", "png", "gif")) { val good = file(name, 60, 60); repeat(3000) { Stickers.look(good.copyOf(r.nextInt(24, good.size + 1)).also { b -> repeat(6) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() } }) } }
    }

    /**
     * A file that names one size to a reader who takes every mark for one with a length, and another, any size at all, to
     * those who know better: the large picture stands behind a segment that has a small one's header in it.
     */
    @Test fun noPictureHidesInsideAnother() {
        val large = file("jpg", 400, 300)
        assertEquals(400 to 300, Jpeg.size(large))
        val small = byteArrayOf(0xff.toByte(), 0xc0.toByte(), 0, 11, 8, 0, 16, 0, 16, 1, 1, 0x11, 0, 0xff.toByte(), 0xda.toByte(), 0, 8, 1, 1, 0, 0, 63, 0)
        for (mark in listOf(0xd0, 0xd7, 0xd8, 0x01, 0x00, 0x02, 0xbf, 0xc3, 0xc5, 0xc8, 0xc9, 0xcf)) {
            // The segment begins where the length read behind the mark leads to.
            val inside = ByteArray(300); small.copyInto(inside, 40)
            val trap = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), mark.toByte(), 0xff.toByte(), 0xe5.toByte(), (302 shr 8).toByte(), 302.toByte()) + inside + large.copyOfRange(2, large.size)
            assertNull(Jpeg.size(trap), "mark ${mark.toString(16)}"); assertNull(Stickers.look(trap), "mark ${mark.toString(16)}")
        }
        // Tables may stand anywhere before the picture, as cameras and programs write them.
        val table = byteArrayOf(0xff.toByte(), 0xcc.toByte(), 0, 4, 0, 1, 0xff.toByte(), 0xfe.toByte(), 0, 5, 1, 2, 3)
        assertEquals(400 to 300, Jpeg.size(large.copyOf(2) + table + large.copyOfRange(2, large.size)))
    }

    @Test fun keysAreTheHashOfTheBytes() {
        val bytes = file("png", 30, 30); val key = Stickers.key(bytes)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, key)
        assertTrue(Stickers.validKey(key)); assertFalse(Stickers.validKey(key.uppercase())); assertFalse(Stickers.validKey(key.drop(1))); assertFalse(Stickers.validKey("../" + key.drop(3)))
    }
}
