package com.kc.board.net

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PicturePiecesTest {
    private fun noise(side: Int) = ByteArrayOutputStream().also { out ->
        val r = Random(side)
        ImageIO.write(BufferedImage(side, side, BufferedImage.TYPE_INT_RGB).also { for (y in 0 until side) for (x in 0 until side) it.setRGB(x, y, r.nextInt(0x1000000)) }, "png", out)
    }.toByteArray()

    @Test fun picturesOfAnySizeComeThrough() {
        for (side in listOf(5, 60, 64, 200, 380)) {
            val picture = noise(side); val key = Stickers.key(picture); val whole = PicturePieces(key)
            val pieces = Piece.cut(key, picture)
            for ((i, piece) in pieces.withIndex()) {
                assertNull(whole.picture)
                for (bytes in listOf(RoomWire.encode(Request.Give(piece)), RoomWire.encode(Update.Part(piece)))) assertTrue(bytes.size <= 16 * 1024)
                val there = assertNotNull(RoomWire.request(RoomWire.encode(Request.Give(piece))) as? Request.Give).piece
                val back = assertNotNull(RoomWire.update(RoomWire.encode(Update.Part(piece))) as? Update.Part).piece
                for (one in listOf(there, back)) { assertEquals(Triple(key, i, pieces.size), Triple(one.key, one.index, one.count)); assertTrue(piece.bytes.contentEquals(one.bytes)) }
                whole.add(there)
            }
            assertTrue(picture.contentEquals(whole.picture)); assertTrue(!whole.broken)
        }
        assertTrue(Piece.cut("x", ByteArray(Stickers.MAX_BYTES)).size == Piece.MAX_COUNT)
    }

    @Test fun whatDoesNotFitIsNothing() {
        val picture = noise(100); val key = Stickers.key(picture); val pieces = Piece.cut(key, picture)
        assertTrue(pieces.size > 2)
        for (order in listOf(listOf(1), listOf(0, 2), listOf(0, 0))) PicturePieces(key).let { w -> order.forEach { w.add(pieces[it]) }; assertTrue(w.broken); w.add(pieces[1]); assertNull(w.picture) }
        // Whole, but not what the key says; and what the key says, but no picture.
        val other = Stickers.key(noise(99)); PicturePieces(other).let { w -> Piece.cut(other, picture).forEach(w::add); assertTrue(w.broken); assertNull(w.picture) }
        val text = ByteArray(30_000) { it.toByte() }; val t = Stickers.key(text); PicturePieces(t).let { w -> Piece.cut(t, text).forEach(w::add); assertTrue(w.broken); assertNull(w.picture) }
        assertNull(RoomWire.request(RoomWire.encode(Request.Show("not a key")))); assertNotNull(RoomWire.request(RoomWire.encode(Request.Show(key)))); assertNotNull(RoomWire.request(RoomWire.encode(Request.Fetch(key))))
    }
}
