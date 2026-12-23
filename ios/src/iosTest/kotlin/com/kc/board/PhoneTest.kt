package com.kc.board

import android.graphics.Bitmap
import android.graphics.Rect
import com.kc.board.net.NearbyTransport
import com.kc.board.net.PartyPhase
import com.kc.board.net.PartyState
import com.kc.board.net.Request
import com.kc.board.net.RoomIdentity
import com.kc.board.net.RoomPhase
import com.kc.board.net.RoomState
import com.kc.board.net.numericIp6
import com.kc.board.online.AiOpponents
import com.kc.board.online.LocalAiModel
import com.kc.board.online.ServerCertificate
import com.kc.board.shared.ai.AiMessage
import com.kc.board.shared.ai.AiReply
import com.kc.board.ui.PhotoLook
import com.kc.board.ui.RoomQrCodec
import com.kc.board.ui.ScreenWatch
import com.kc.board.ui.cropBox
import com.kc.board.ui.glideMillis
import com.kc.board.ui.grid
import com.kc.board.ui.renderPhoto
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The iPhone's own stand-ins for what Android gives the app, checked against what Android and OpenSSL produce. */
class PhoneTest {
    @Test fun jsonReadsAndWrites() {
        val json = JSONObject("""{"a":1,"big":9007199254740993,"d":1.5,"t":"x\"\\\n\u4e2d","n":null,"b":true,"o":{"l":[1,"2",{}]}}""")
        assertEquals(1, json.getInt("a")); assertEquals(9007199254740993, json.getLong("big"))
        assertEquals("x\"\\\n中", json.getString("t"))
        assertTrue(json.isNull("n") && json.isNull("missing") && json.has("n") && !json.has("missing"))
        assertEquals(2, json.getJSONObject("o").getJSONArray("l").optInt(1))
        assertEquals("7", JSONObject().put("x", 7).optString("x"))
        assertFalse(JSONObject().put("x", 1).put("x", null as String?).has("x"))
        assertEquals(json.toString(), JSONObject(json.toString()).toString())
        for (bad in listOf("", "{", "[1", "{\"a\"}", "{} x", "nul", "{\"a\":01x}")) assertFailsWith<JSONException>(bad) { JSONObject(bad) }
        assertEquals(0, JSONArray("[]").length())
    }

    @Test fun urlText() {
        val text = "弈叙 a+b&c=%/~"
        assertEquals("%E5%BC%88%E5%8F%99+a%2Bb%26c%3D%25%2F%7E", URLEncoder.encode(text, "UTF-8"))
        assertEquals(text, URLDecoder.decode(URLEncoder.encode(text, "UTF-8"), "UTF-8"))
    }

    @Test fun certificateKeyAndDates() {
        val der = Base64.decode(Vectors.CERTIFICATE)
        val read = ServerCertificate.read(der)
        assertEquals(Vectors.PIN, ServerCertificate.fingerprint(read.key))
        assertNull(ServerCertificate.problem(der, Vectors.PIN, read.from))
        assertNotNull(ServerCertificate.problem(der, Vectors.PIN, "20200101000000"))
        assertNotNull(ServerCertificate.problem(der, Vectors.PIN, "29990101000000"))
        assertNotNull(ServerCertificate.problem(der, "A".repeat(43) + "=", read.from))
        assertNotNull(ServerCertificate.problem(der.copyOf(der.size / 2), Vectors.PIN, read.from))
        assertNotNull(ServerCertificate.problem(null, Vectors.PIN, read.from))
    }

    @Test fun signaturesMatchAndroid() {
        val join = Request.Join("1234", "棋友", "token", false, publicKey = Vectors.PUBLIC_KEY, signature = Vectors.SIGNATURE)
        assertTrue(RoomIdentity.verify("1234", "0123456789abcd", "00ff", join))
        assertFalse(RoomIdentity.verify("1235", "0123456789abcd", "00ff", join))
        val mine = RoomIdentity.create()
        assertEquals(182, mine.publicKey.length)
        val signed = join.copy(publicKey = mine.publicKey, signature = mine.sign("1234", "0123456789abcd", "00ff", "token"))
        assertTrue(RoomIdentity.verify("1234", "0123456789abcd", "00ff", signed))
        assertFalse(RoomIdentity.verify("1234", "0123456789abcd", "00fe", signed))
        assertTrue(RoomIdentity.verify("1234", "0123456789abcd", "00ff", signed.copy(signature = RoomIdentity(mine.publicKey, mine.privateKey).sign("1234", "0123456789abcd", "00ff", "token"))))
        println("IPHONE-VECTOR ${mine.publicKey} ${signed.signature}")
    }

    @Test fun addresses() {
        assertEquals(1, numericIp6("::1")?.last())
        for (bad in listOf("1.2.3.4", "::ffff:1.2.3.4", "fe80::1%en0", "zz", "")) assertNull(numericIp6(bad), bad)
    }

    @Test fun aiRequestCarriesTheQuestion() {
        for (effort in listOf("", "low")) {
            val body = AiOpponents.chatBody(LocalAiModel("id", "名", "https://example.com/v1", "m", reasoningEffort = effort), listOf(AiMessage("user", "出牌")))
            assertEquals("出牌", body.getJSONArray("messages").getJSONObject(0).getString("content"))
        }
    }

    /** On the threads the app works on, which have half a megabyte of stack: going one call deeper per letter would end the app. */
    @Test fun longTextsOnAnotherThread() = runBlocking(Dispatchers.Default) {
        val thoughts = "<think>" + "先看对手的炮。\n".repeat(20_000) + "</think>"
        assertEquals(1, AiReply.parse(thoughts + "{\"choice\": 2, \"say\": \"" + "好".repeat(20_000) + "\"}", 3)?.index)
        // The longest codes the scanner looks at: somebody else's, full of text.
        for (letter in listOf("x", "棋", "\\\"")) assertNull(RoomQrCodec.invitation("{\"t\":\"" + letter.repeat(500 / letter.length) + "\"}"))
        assertNull(RoomQrCodec.invitation("kboard://room/direct?endpoint=" + "x".repeat(480)))
    }

    @Test fun pagesComeToRestWhenTheyLookSo() {
        // Three pixels to a point: a slow push, and a hard flick, which takes the library more than four seconds.
        assertTrue(glideMillis(1500f, 45f) in 1700..1800)
        assertTrue(glideMillis(-9000f, 45f) in 2600..2700)
        assertEquals(0, glideMillis(30f, 45f))
    }

    @Test fun screenStaysOnAtATableUntilNothingHappensThere() {
        val watch = ScreenWatch(); val quiet = ScreenWatch.QUIET_MS; val carrying = ScreenWatch.CARRYING_MS
        assertFalse(watch.staysOn(null, null, false, 0)); assertFalse(watch.staysOn(RoomState(), PartyState(), false, 1))
        val lobby = RoomState(phase = RoomPhase.LOBBY)
        assertTrue(watch.staysOn(lobby, null, false, 1_000)); assertTrue(watch.staysOn(lobby, null, false, 999 + quiet)); assertFalse(watch.staysOn(lobby, null, false, 1_000 + quiet))
        // Somebody moves: it stays on again.
        val playing = lobby.copy(phase = RoomPhase.PLAYING, revision = 1)
        assertTrue(watch.staysOn(playing, null, false, 2 * quiet)); assertFalse(watch.staysOn(playing.copy(phase = RoomPhase.DISCONNECTED), null, false, 2 * quiet + 1))
        assertTrue(watch.staysOn(null, PartyState(phase = PartyPhase.CONNECTED), false, 3 * quiet))
        // The phone that carries the room or ledger waits longer; a server carries an internet room.
        for ((state, stays) in listOf(lobby.copy(isHost = true, transport = NearbyTransport.LAN) to true, lobby.copy(isHost = true, transport = NearbyTransport.INTERNET) to false)) {
            assertTrue(watch.staysOn(state, null, false, 0)); assertEquals(stays, watch.staysOn(state, null, false, carrying - 1)); assertFalse(watch.staysOn(state, null, false, carrying))
        }
        val ledger = PartyState(phase = PartyPhase.CONNECTED, hosting = true)
        assertTrue(watch.staysOn(null, ledger, false, 0)); assertTrue(watch.staysOn(null, ledger, false, carrying - 1)); assertFalse(watch.staysOn(null, ledger, false, carrying))
        // Left, but kept for the others: until they have gone.
        assertTrue(watch.staysOn(RoomState(), null, true, 0)); assertTrue(watch.staysOn(RoomState(), null, true, 100 * carrying))
    }

    @Test fun picturesKeepTheirColoursAndPlaces() {
        val (w, h) = 40 to 20
        val red = 0xffff0000.toInt(); val blue = 0xff0000ff.toInt()
        val from = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        from.setPixels(IntArray(w * h) { if (it % w < w / 2) red else blue }, 0, w, 0, 0, w, h)
        fun Bitmap.at(x: Int, y: Int) = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }[y * width + x]
        assertEquals(red, from.at(2, 2)); assertEquals(blue, from.at(37, 2))
        val same = renderPhoto(from, Rect(0, 0, w, h), 1700, PhotoLook(), false)
        assertEquals(w to h, same.width to same.height)
        assertEquals(red, same.at(2, 2)); assertEquals(blue, same.at(37, 17))
        val right = renderPhoto(from, cropBox(w, h, 1f, 1f, 1f, 0f), 1700, PhotoLook(), false)
        assertEquals(20 to 20, right.width to right.height); assertEquals(blue, right.at(10, 10))
        val grey = renderPhoto(from, Rect(0, 0, w, h), 1700, PhotoLook(saturation = 0f), false).at(2, 2)
        assertEquals(grey and 255, grey ushr 8 and 255); assertEquals(grey and 255, grey ushr 16 and 255)
        val turned = Bitmap.createBitmap(from, 0, 0, w, h, android.graphics.Matrix().apply { setRotate(90f) }, true)
        assertEquals(h to w, turned.width to turned.height)
        assertEquals(red, turned.at(10, 3)); assertEquals(blue, turned.at(10, 36))
        renderPhoto(from, Rect(0, 0, w, h), 1700, PhotoLook(blur = 12f), false)
    }

    @Test fun invitationPicture() {
        val invite = assertNotNull(RoomQrCodec.invitation(Vectors.INVITE))
        val grid = RoomQrCodec.grid(invite)
        assertTrue(grid.get(4, 4) && !grid.get(3, 3) && !grid.get(grid.width - 1, 10))
        assertNotNull(invite.link)
    }
}
