package com.kc.board.shared.image

import java.awt.image.BufferedImage
import java.awt.image.IndexColorModel
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.metadata.IIOMetadataNode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The player for moving stickers: files written by Java, compared with the points that went into them. (Java's own reader is
 * no measure: it mixes up the rows of interlaced pictures that are only a few points high.)
 */
class GifTest {
    /** One frame as it goes into the file: where it lies, its points as numbers of colours, and what happens to it afterwards. */
    private class Part(val left: Int, val top: Int, val w: Int, val h: Int, val points: IntArray, val transparent: Int = -1,
                       val disposal: String = "none", val delay: Int = 5, val interlaced: Boolean = false, val own: Boolean = false)

    /** The colours of the whole file, and those of frames that bring their own. */
    private val common = Random(3).let { r -> IntArray(256) { (255 shl 24) or r.nextInt(0x1000000) } }
    private val own = Random(4).let { r -> IntArray(256) { (255 shl 24) or r.nextInt(0x1000000) } }

    private fun table(kind: String, colors: IntArray, n: Int) = IIOMetadataNode("${kind}ColorTable").apply {
        setAttribute("sizeOf${kind}ColorTable", "$n"); setAttribute("sortFlag", "FALSE")
        if (kind == "Global") setAttribute("backgroundColorIndex", "0")
        for (i in 0 until n) appendChild(IIOMetadataNode("ColorTableEntry").apply {
            setAttribute("index", "$i"); setAttribute("red", "${colors[i] shr 16 and 255}"); setAttribute("green", "${colors[i] shr 8 and 255}"); setAttribute("blue", "${colors[i] and 255}")
        })
    }
    private fun IIOMetadataNode.child(name: String) = getElementsByTagName(name).item(0) as IIOMetadataNode?

    private fun write(width: Int, height: Int, parts: List<Part>, bits: Int = 8): ByteArray {
        val n = 1 shl bits
        val out = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("gif").next()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            val stem = writer.getDefaultStreamMetadata(null)
            val screen = stem.getAsTree(stem.nativeMetadataFormatName) as IIOMetadataNode
            (screen.child("LogicalScreenDescriptor") ?: IIOMetadataNode("LogicalScreenDescriptor").also(screen::appendChild)).apply {
                setAttribute("logicalScreenWidth", "$width"); setAttribute("logicalScreenHeight", "$height")
                setAttribute("colorResolution", "8"); setAttribute("pixelAspectRatio", "0")
            }
            screen.child("GlobalColorTable")?.let(screen::removeChild); screen.appendChild(table("Global", common, n))
            stem.setFromTree(stem.nativeMetadataFormatName, screen)
            writer.prepareWriteSequence(stem)
            for (part in parts) {
                val model = IndexColorModel(bits, n, if (part.own) own else common, 0, false, part.transparent, java.awt.image.DataBuffer.TYPE_BYTE)
                val image = BufferedImage(part.w, part.h, BufferedImage.TYPE_BYTE_INDEXED, model)
                image.raster.setPixels(0, 0, part.w, part.h, part.points)
                val how = writer.defaultWriteParam.apply { progressiveMode = if (part.interlaced) ImageWriteParam.MODE_DEFAULT else ImageWriteParam.MODE_DISABLED }
                val notes = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), how)
                val tree = notes.getAsTree(notes.nativeMetadataFormatName) as IIOMetadataNode
                tree.child("ImageDescriptor")!!.apply {
                    setAttribute("imageLeftPosition", "${part.left}"); setAttribute("imageTopPosition", "${part.top}"); setAttribute("interlaceFlag", if (part.interlaced) "TRUE" else "FALSE")
                }
                tree.child("LocalColorTable")?.let(tree::removeChild)
                if (part.own) tree.insertBefore(table("Local", own, n), tree.child("GraphicControlExtension"))
                tree.child("GraphicControlExtension")!!.apply {
                    setAttribute("disposalMethod", part.disposal); setAttribute("userInputFlag", "FALSE"); setAttribute("delayTime", "${part.delay}")
                    setAttribute("transparentColorFlag", if (part.transparent >= 0) "TRUE" else "FALSE"); setAttribute("transparentColorIndex", "${maxOf(part.transparent, 0)}")
                }
                notes.setFromTree(notes.nativeMetadataFormatName, tree)
                writer.writeToSequence(IIOImage(image, null, notes), how)
            }
            writer.endWriteSequence()
        }
        return out.toByteArray()
    }

    /** Lays the frames over each other by the rules of the format. */
    private fun expected(width: Int, height: Int, parts: List<Part>): List<IntArray> {
        var screen = IntArray(width * height)
        return parts.map { part ->
            val kept = screen.copyOf()
            for (y in 0 until part.h) for (x in 0 until part.w) {
                val color = part.points[y * part.w + x]
                if (color != part.transparent && part.left + x < width && part.top + y < height) screen[(part.top + y) * width + part.left + x] = (if (part.own) own else common)[color]
            }
            screen.copyOf().also {
                when (part.disposal) {
                    "restoreToPrevious" -> screen = kept
                    "restoreToBackgroundColor" -> for (y in part.top until minOf(part.top + part.h, height)) for (x in part.left until minOf(part.left + part.w, width)) screen[y * width + x] = 0
                }
            }
        }
    }

    private fun compare(width: Int, height: Int, parts: List<Part>, bits: Int = 8) {
        val bytes = write(width, height, parts, bits)
        val gif = assertNotNull(Gif.read(bytes)); val player = gif.Player()
        assertEquals(width to height, gif.width to gif.height); assertEquals(parts.size, gif.count); assertEquals(bytes.size, gif.end)
        val wanted = expected(width, height, parts)
        // Twice round: the second time must not see anything of the first.
        repeat(2) { round ->
            for ((i, part) in parts.withIndex()) {
                assertEquals(if (part.delay <= 1) 100 else part.delay * 10, player.next()); assertEquals(i, player.index)
                assertTrue(wanted[i].contentEquals(player.pixels), "round $round frame $i of ${width}x$height, $bits bits")
            }
        }
        assertEquals(parts.sumOf { if (it.delay <= 1) 100 else it.delay * 10 }, gif.duration)
    }

    @Test fun everySizeAndDepth() {
        val r = Random(11)
        for (bits in listOf(1, 2, 4, 8)) for ((w, h) in listOf(1 to 1, 1 to 9, 7 to 3, 16 to 16, 33 to 64, 131 to 90)) for (interlaced in listOf(false, true)) {
            // Noise fills the table of codes and starts it afresh; flat and striped pictures make long codes.
            for (kind in 0..2) compare(w, h, listOf(Part(0, 0, w, h, IntArray(w * h) { i -> when (kind) { 0 -> r.nextInt(1 shl bits); 1 -> 1; else -> (i / 5) % (1 shl bits) } }, interlaced = interlaced)), bits)
        }
        compare(400, 300, listOf(Part(0, 0, 400, 300, IntArray(120_000) { (it % 400) / 3 xor (it / 400) and 255 })))
    }

    @Test fun framesLieOverEachOther() {
        val r = Random(12)
        repeat(60) {
            val w = r.nextInt(8, 60); val h = r.nextInt(8, 60)
            compare(w, h, List(r.nextInt(2, 9)) { i ->
                val left = if (i == 0) 0 else r.nextInt(0, w); val top = if (i == 0) 0 else r.nextInt(0, h)
                val fw = r.nextInt(1, w - left + 1); val fh = r.nextInt(1, h - top + 1)
                Part(left, top, fw, fh, IntArray(fw * fh) { r.nextInt(16) }, transparent = if (r.nextBoolean()) r.nextInt(16) else -1,
                    disposal = listOf("none", "doNotDispose", "restoreToBackgroundColor", "restoreToPrevious").random(r), delay = r.nextInt(0, 30),
                    interlaced = r.nextBoolean(), own = r.nextInt(3) == 0)
            }, bits = 4)
        }
    }

    @Test fun nothingButAWholePictureOfSensibleSize() {
        val good = write(20, 10, List(3) { i -> Part(0, 0, 20, 10, IntArray(200) { (it + i) % 256 }) })
        assertNotNull(Gif.read(good)); assertEquals(20 to 10, Gif.size(good)); assertNull(Gif.size(ByteArray(40)))
        // Broken off anywhere it is no picture, except between two frames, where only the mark at the end is missing.
        val whole = (13 until good.size).mapNotNull { n -> Gif.read(good.copyOf(n))?.let { n to it.count } }
        assertTrue(whole.size <= 5, "$whole"); assertEquals(good.size - 1 to 3, whole.last()); assertEquals(1, whole.first().second)
        // What follows the end is not part of it.
        assertEquals(good.size, assertNotNull(Gif.read(good + ByteArray(50) { 7 })).end)
        fun with(at: Int, value: Int) = good.copyOf().also { it[at] = value.toByte(); it[at + 1] = (value shr 8).toByte() }
        assertNull(Gif.read(with(6, 0))); assertNull(Gif.read(with(6, 801))); assertNull(Gif.read(with(8, 65535)))
        assertEquals(65535, Gif.size(with(8, 65535))?.second)
        val large = with(6, 800).also { it[8] = 0x20; it[9] = 3 }
        assertNull(Gif.read(large), "800 x 800 is more than a sticker needs")
    }

    @Test fun remarksAreLeftOutAndNothingElse() {
        val r = Random(14)
        val parts = List(5) { Part(it, it, 30, 20, IntArray(600) { r.nextInt(16) }, transparent = 3, disposal = "restoreToBackgroundColor", delay = 7 + it, own = it == 2) }
        val good = write(40, 30, parts, bits = 4)
        fun block(kind: Int, vararg texts: String) = byteArrayOf(0x21, kind.toByte()) + texts.fold(ByteArray(0)) { all, t -> all + t.length.toByte() + t.encodeToByteArray() } + 0
        val round = block(0xff, "NETSCAPE2.0", "\u0001\u0000\u0000"); val head = 13 + 3 * 16
        val noted = good.copyOf(head) + block(0xfe, "made by somebody", "at home") + round + block(0xff, "XMP DataXMP", "where and when") + good.copyOfRange(head, good.size - 1) +
            block(0xfe, "the end") + 0x3b
        val gif = assertNotNull(Gif.read(noted + ByteArray(9)))
        val plain = gif.plain()
        assertTrue(plain.contentEquals(good.copyOf(head) + round + good.copyOfRange(head, good.size)), "only the remarks and what follows the end are gone")
        val a = gif.Player(); val b = assertNotNull(Gif.read(plain)).Player()
        repeat(12) { assertEquals(a.next(), b.next()); assertTrue(a.pixels.contentEquals(b.pixels)) }
        assertTrue(assertNotNull(Gif.read(good)).plain() === good, "nothing to leave out")
    }

    @Test fun whetherItMovesIsKnownOfTheLargestToo() {
        val still = write(900, 700, listOf(Part(0, 0, 900, 700, IntArray(630_000)))); val moving = write(900, 700, List(2) { Part(0, 0, 900, 700, IntArray(630_000)) })
        assertNull(Gif.read(still)); assertNull(Gif.read(moving))
        assertTrue(Gif.moves(moving)); assertTrue(!Gif.moves(still)); assertTrue(!Gif.moves(still.copyOf(500))); assertTrue(!Gif.moves(ByteArray(99)))
    }

    /** From a stranger: whatever the bytes, it ends in good time and stays inside its picture. */
    @Test fun damagedFilesDoNoHarm() {
        val r = Random(13)
        val good = write(64, 48, List(4) { Part(0, 0, 64, 48, IntArray(64 * 48) { r.nextInt(64) }, interlaced = it % 2 == 1, disposal = "restoreToPrevious") })
        var read = 0
        repeat(4000) {
            val bad = good.copyOf().also { b -> repeat(r.nextInt(1, 9)) { b[r.nextInt(6, b.size)] = r.nextInt(256).toByte() } }
            val gif = Gif.read(bad) ?: return@repeat
            read++
            val player = gif.Player(); repeat(minOf(gif.count, 20)) { assertTrue(player.next() >= 20) }
            assertEquals(gif.count, assertNotNull(Gif.read(gif.plain())).count); Gif.moves(bad)
            assertEquals(gif.width * gif.height, player.pixels.size)
        }
        assertTrue(read > 500, "only $read of the damaged files were read at all")
    }
}
