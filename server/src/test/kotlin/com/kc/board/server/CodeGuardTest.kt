package com.kc.board.server

import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Four-digit room and ledger codes must not be found by trying them all. */
class CodeGuardTest {
    private fun run(block: suspend Api.() -> Unit) {
        val db = Database(Files.createTempFile("kboard-codes", ".db").also { it.toFile().deleteOnExit() }.toString())
        val rooms = RoomHub()
        try { runApi(gateway = RoutingGateway(rooms, PartyHub(db)), db = db, block = block) } finally { rooms.close() }
    }

    private suspend fun Api.connect(path: String, token: String) =
        client.webSocket(path, request = { header(HttpHeaders.Authorization, "Bearer $token") }) { }

    @Test
    fun anAccountThatKeepsGuessingIsRefusedEvenTheRightCode() = run {
        val owner = joinToken("owner01")
        val party = json(post("/parties", """{"title":"","mode":"CHIPS","chips":500}""", owner))["code"]!!.jsonPrimitive.content
        val room = json(post("/rooms", """{"game":"GOMOKU","seats":2}""", owner))["code"]!!.jsonPrimitive.content
        val nosy = joinToken("nosy001")
        val wrong = (1000..9999).asSequence().map { it.toString() }.filter { it != party && it != room }.iterator()
        // Room codes, ledger codes and connections all draw on the same allowance.
        repeat(CodeGuard.MISSES - 2) { i ->
            assertEquals(HttpStatusCode.NotFound, get((if (i % 2 == 0) "/parties/" else "/rooms/") + wrong.next(), nosy).status)
        }
        connect("/ws?party=${wrong.next()}", nosy)
        connect("/ws?room=${wrong.next()}", nosy)
        for (path in listOf("/parties/$party", "/rooms/$room", "/parties/${wrong.next()}"))
            assertEquals(HttpStatusCode.TooManyRequests, get(path, nosy).status, path)
        assertFailsWith<Exception> { connect("/ws?party=$party", nosy) }
        // Others are not affected, and waiting helps.
        assertEquals(HttpStatusCode.OK, get("/parties/$party", owner).status)
        env.advance(CodeGuard.SECONDS_PER_MISS * 1000L + 1)
        assertEquals(HttpStatusCode.OK, get("/parties/$party", nosy).status)
    }

    /** Asked all at once, or by trying to end other people's ledgers, no more codes are answered than one by one. */
    @Test
    fun guessingAllAtOnceOrThroughAnotherDoorIsNoFaster() = run {
        val token = joinToken("nosy001")
        val answers = coroutineScope {
            (1000 until 1000 + CodeGuard.MISSES * 4).map { code ->
                async { if (code % 2 == 0) get("/rooms/$code", token).status else post("/parties/$code/end", "{}", token).status }
            }.awaitAll()
        }
        assertEquals(CodeGuard.MISSES, answers.count { it == HttpStatusCode.NotFound })
        assertEquals(CodeGuard.MISSES * 3, answers.count { it == HttpStatusCode.TooManyRequests })
    }

    @Test
    fun rightCodesAreNeverCounted() = run {
        val owner = joinToken("owner01")
        val room = json(post("/rooms", """{"game":"GOMOKU","seats":2}""", owner))["code"]!!.jsonPrimitive.content
        val friend = joinToken("friend1")
        repeat(CodeGuard.MISSES * 3) { assertEquals(HttpStatusCode.OK, get("/rooms/$room", friend).status) }
    }
}
