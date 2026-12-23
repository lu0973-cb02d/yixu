package com.kc.board.ui

import com.kc.board.net.LanEndpoint
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The oldest invitations: flat JSON from version 1. */
class RoomQrCodecTest {
    private val code = """{"v":1,"t":"lan","ip":"192.168.1.5","port":5138,"rc":"1234","tk":"AbCdEf12","n":"小\"明\" \u4e2d"}"""

    @Test fun anOldCodeIsRead() {
        for (text in listOf(code, code.replace(",", " ,\n  ").replace(":", " : "))) {
            val invite = checkNotNull(RoomQrCodec.invitation(text)) { text }
            assertEquals("1234", invite.code); assertEquals(LanEndpoint.from("192.168.1.5", 5138), invite.endpoint)
        }
        assertEquals("", RoomQrCodec.invitation(code.replace("\"rc\":\"1234\",", "\"rc\":null,"))?.code)
    }

    @Test fun whatIsNotOneIsLeftAlone() {
        for (wrong in listOf(
            code.dropLast(1), code.replace("5138", "05138"), code.replace("\\u4e2d", "\\u4e2"), code.replace("\\u4e2d", "\\x"), code.replace("小", "小\n"),
            code.replace("\"v\":1,", "\"v\":1,,"), code.replace("}", ",}"), code.replace("\"v\":1", "\"v\":3"), code.replace("\"t\":\"lan\"", "\"t\":\"ble\""),
            code.replace("\"n\"", "\"v\""), code.replace("\"n\"", "\"名\""), "{\"t\":\"" + "x".repeat(500) + "\"}", "{\"t\":\"" + "\\\"".repeat(250) + "\"}", "{}",
        )) assertNull(wrong, RoomQrCodec.invitation(wrong))
    }

    /** Reading by hand replaced this pattern; short texts, changed at random, have to mean the same to both. */
    @Test fun readsAsThePatternBeforeItDid() {
        val field = Regex("""\s*"([a-zA-Z][a-zA-Z0-9_]*)"\s*:\s*("(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*"|-?(?:0|[1-9][0-9]*)|null)\s*""")
        fun before(text: String): Map<String, String>? {
            val body = text.substring(1, text.lastIndex); val fields = mutableMapOf<String, String>(); var offset = 0
            while (offset < body.length) {
                val member = field.find(body, offset) ?: return null
                if (member.range.first != offset || fields.size >= 24) return null
                if (fields.put(member.groupValues[1], member.groupValues[2].removeSurrounding("\"")) != null) return null
                offset = member.range.last + 1
                if (offset == body.length) break
                if (body[offset++] != ',' || offset == body.length) return null
            }
            return fields
        }
        val random = Random(20261223); val pieces = listOf("\"", "\\", ",", ":", " ", "\t", "\u3000", "\u0001", "0", "7", "-", "null", "\\u4e2d", "\\\"", "中", "a", "\"a\":1", "{", "}")
        var read = 0
        repeat(20_000) {
            var text = code
            repeat(random.nextInt(4)) {
                val at = random.nextInt(1, text.length); val until = minOf(text.length, at + random.nextInt(3))
                text = text.substring(0, at) + (if (random.nextBoolean()) pieces.random(random) else "") + text.substring(until)
            }
            if (!text.startsWith('{') || !text.endsWith('}') || text.trim() != text) return@repeat
            val fields = before(text)
            assertEquals(text, fields, RoomQrCodec.flatJson(text))
            if (fields != null) read++
        }
        assertEquals("some of them are still whole", true, read > 3_000)
    }
}
