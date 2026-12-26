package com.kc.board.server

import com.kc.board.net.Stickers
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.*
import kotlinx.serialization.json.*

/** Stickers that go with the account. */
class StickerApiTest {
    /** A picture of its own for every [n]: noise, which cannot be packed, or one colour. */
    private fun picture(n: Int, side: Int = 24, kind: String = "png", noise: Boolean = true): ByteArray {
        val r = Random(n); val image = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until side) for (x in 0 until side) image.setRGB(x, y, if (noise) r.nextInt(0x1000000) else n)
        return ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, kind, it)) }.toByteArray()
    }
    private fun image(bytes: ByteArray) = buildJsonObject { put("image", Base64.getEncoder().encodeToString(bytes)) }.toString()
    private fun key(bytes: ByteArray) = buildJsonObject { put("key", Stickers.key(bytes)) }.toString()
    private fun keys(vararg of: ByteArray) = buildJsonObject { putJsonArray("keys") { of.forEach { add(Stickers.key(it)) } } }.toString()
    private suspend fun Api.list(r: HttpResponse): List<String> {
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val body = json(r); assertEquals(60, body["limit"]!!.jsonPrimitive.int)
        return body["items"]!!.jsonArray.map { it.jsonObject["key"]!!.jsonPrimitive.content }
    }
    private suspend fun Api.refused(r: HttpResponse, status: HttpStatusCode, code: String) {
        assertEquals(status, r.status, r.bodyAsText()); assertEquals(code, json(r)["error"]!!.jsonPrimitive.content)
    }

    @Test fun theyGoWithTheAccountAndTheNewestComesFirst() = runApi {
        val a = joinToken("安娜"); val b = joinToken("小本")
        assertEquals(emptyList(), list(get("/stickers", a)))
        val one = picture(1); val two = picture(2, kind = "jpg"); val three = picture(3, 60, "gif")
        list(post("/stickers", image(one), a)); env.advance(1); list(post("/stickers", image(two), a)); env.advance(1)
        val r = post("/stickers", image(three), a)
        assertEquals(listOf(three, two, one).map(Stickers::key), list(r))
        val first = json(r)["items"]!!.jsonArray[0].jsonObject
        assertEquals("gif", first["kind"]!!.jsonPrimitive.content); assertEquals(60, first["width"]!!.jsonPrimitive.int); assertEquals(three.size, first["size"]!!.jsonPrimitive.int)
        // The same on another device, and nobody else's.
        val again = json(importIdentity(a))["token"]!!.jsonPrimitive.content
        assertEquals(3, list(get("/stickers", again)).size); assertEquals(emptyList(), list(get("/stickers", b)))
        // One that is there already moves to the front instead of coming twice.
        env.advance(1); assertEquals(listOf(one, three, two).map(Stickers::key), list(post("/stickers", image(one), a)))
        assertEquals(listOf(one, two).map(Stickers::key), list(post("/stickers/delete", keys(three), a)))
        assertEquals(HttpStatusCode.Unauthorized, get("/stickers").status); assertEquals(HttpStatusCode.Unauthorized, post("/stickers", image(one)).status)
        assertEquals(HttpStatusCode.Unauthorized, get("/stickers/" + Stickers.key(one)).status)
    }

    @Test fun somebodyElsesIsCollectedByItsKey() = runApi {
        val a = joinToken("安娜"); val b = joinToken("小本"); val one = picture(1)
        refused(post("/stickers", key(one), b), HttpStatusCode.NotFound, "no_sticker")
        list(post("/stickers", image(one), a))
        val file = get("/stickers/" + Stickers.key(one), b)
        assertContentEquals(one, Base64.getDecoder().decode(json(file)["image"]!!.jsonPrimitive.content)); assertEquals("png", json(file)["kind"]!!.jsonPrimitive.content)
        assertEquals("private, max-age=31536000, immutable", file.headers[HttpHeaders.CacheControl])
        assertEquals(listOf(Stickers.key(one)), list(post("/stickers", key(one), b)))
        // Kept once on the server, and until the last of them has deleted it.
        list(post("/stickers/delete", keys(one), a)); assertEquals(HttpStatusCode.OK, get("/stickers/" + Stickers.key(one), a).status)
        list(post("/stickers/delete", keys(one), b)); refused(get("/stickers/" + Stickers.key(one), a), HttpStatusCode.NotFound, "no_sticker")
        for (nonsense in listOf("x", "..%2F..%2Fetc", Stickers.key(one).uppercase())) refused(get("/stickers/$nonsense", a), HttpStatusCode.NotFound, "no_sticker")
    }

    @Test fun onlyPicturesAndNoMoreThanFit() = runApi {
        val a = joinToken("安娜")
        for (bad in listOf(ByteArray(50), "<svg xmlns='http://www.w3.org/2000/svg' onload='x()'/>".toByteArray(), picture(1) + 1, picture(1, 600, noise = false)))
            refused(post("/stickers", image(bad), a), HttpStatusCode.BadRequest, "bad_sticker")
        for (body in listOf("{}", """{"image":"***"}""", """{"key":"abc"}""")) refused(post("/stickers", body, a), HttpStatusCode.BadRequest, "bad_sticker")
        refused(post("/stickers", image(ByteArray(520_000)), a), HttpStatusCode.BadRequest, "bad_sticker")
        refused(post("/stickers", image(ByteArray(1_100_000)), a), HttpStatusCode.PayloadTooLarge, "too_large")
        repeat(60) { env.advance(10_000); assertEquals(HttpStatusCode.OK, post("/stickers", image(picture(it)), a).status) }
        env.advance(60_000)
        refused(post("/stickers", image(picture(99)), a), HttpStatusCode.Conflict, "stickers_full")
        // One of the sixty is still welcome, and there is room again after deleting one.
        assertEquals(60, list(post("/stickers", image(picture(5)), a)).size)
        list(post("/stickers/delete", keys(picture(6)), a)); assertEquals(60, list(post("/stickers", image(picture(99)), a)).size)
        // The largest that may be sent does get through.
        val noise = picture(7, 408); assertTrue(noise.size in 495_000..Stickers.MAX_BYTES, "${noise.size}")
        list(post("/stickers/delete", keys(picture(8)), a)); assertEquals(Stickers.key(noise), list(post("/stickers", image(noise), a)).first())
        // As Android writes it, with a second sign for every "/".
        assertEquals(Stickers.key(noise), list(post("/stickers", image(noise).replace("/", "\\/"), a)).first())
    }

    @Test fun allOfThemTogetherHaveTheirLimit() {
        val db = Database(Files.createTempFile("kboard-stickers", ".db").also { it.toFile().deleteOnExit() }.toString())
        val anna = db.createMember("anna", "安娜", 1)!!
        val service = StickerService(db, { 1 }, room = 5_000)
        val sizes = (1..9).map { picture(it) }; var used = 0
        for (one in sizes) {
            if (used + one.size <= 5_000) { service.add(anna, AddStickerReq(image = Base64.getEncoder().encodeToString(one))); used += one.size }
            else { assertEquals("no_room", assertFailsWith<ApiException> { service.add(anna, AddStickerReq(image = Base64.getEncoder().encodeToString(one))) }.code); break }
        }
        assertTrue(used > 1_000); db.close()
    }
}
