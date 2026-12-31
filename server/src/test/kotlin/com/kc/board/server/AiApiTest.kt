package com.kc.board.server

import com.kc.board.shared.ai.AiAssist
import com.kc.board.shared.ai.AiMessage
import com.kc.board.shared.ai.AiTokenMode
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import com.kc.board.shared.table.TableSession
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

class AiApiTest {
    private val model = AiModelSettings("smart", "聪明", "https://example.invalid/v1", "m1", "sk-test", AiAssist.TACTICS, dailyLimit = 3)
    private val settings = testSettings().copy(ai = AiSettings(listOf(model)))

    /** Answers from a script; records every conversation it was sent. */
    private class Script(vararg replies: String) : AiTransport {
        val queue = ArrayDeque(replies.toList())
        val calls = CopyOnWriteArrayList<List<AiMessage>>()
        override suspend fun complete(model: AiModelSettings, messages: List<AiMessage>): String {
            calls += messages
            val next = queue.removeFirstOrNull() ?: error("no more replies")
            when (next) {
                "!fail" -> throw java.io.IOException("boom")
                "!down" -> throw java.net.http.HttpConnectTimeoutException("no connection")
                "!empty" -> throw UnreadableReply()
            }
            return next
        }
    }

    private val opening = TableSession(TableGame.XIANGQI, 2).encode()
    private fun moveReq(state: String = opening, game: String = "XIANGQI", m: String = "smart") =
        buildJsonObject { put("model", m); put("game", game); put("state", state) }.toString()

    @Test fun listsModelsWithoutKeys() {
        runApi(settings = settings) {
            val token = joinToken("ai_list")
            val r = get("/ai/models", token)
            assertEquals(HttpStatusCode.OK, r.status)
            val text = r.bodyAsText()
            assertFalse("sk-test" in text || "example.invalid" in text, text)
            val m = json(r)["models"]!!.jsonArray.single().jsonObject
            assertEquals("聪明", m["name"]!!.jsonPrimitive.content)
            assertEquals(3, m["remaining"]!!.jsonPrimitive.int)
            assertEquals(HttpStatusCode.Unauthorized, get("/ai/models").status)
        }
    }

    @Test fun movesComeFromTheModelsChoice() {
        val script = Script("想一想……{\"choice\": 1, \"say\": \"开局\"}")
        runApi(settings = settings, aiTransport = script) {
            val token = joinToken("ai_move")
            val body = json(post("/ai/move", moveReq(), token))
            val move = assertIs<TableAction.Move>(TableAction.decode(body["move"]!!.jsonPrimitive.content))
            assertTrue(TableSession(TableGame.XIANGQI, 2).apply(move, 0))
            assertEquals("开局", body["say"]!!.jsonPrimitive.content)
            assertFalse(body["fallback"]!!.jsonPrimitive.boolean)
            assertTrue("可选着法" in script.calls.single()[1].content)
            assertEquals(2, json(get("/ai/models", token))["models"]!!.jsonArray[0].jsonObject["remaining"]!!.jsonPrimitive.int)
        }
    }

    @Test fun retriesOnceThenFallsBack() {
        val script = Script("!fail", "随便走", "unused")
        runApi(settings = settings, aiTransport = script) {
            val token = joinToken("ai_fail")
            val body = json(post("/ai/move", moveReq(), token))
            assertTrue(body["fallback"]!!.jsonPrimitive.boolean)
            assertEquals(2, script.calls.size)
        }
    }

    @Test fun dailyLimitIsPerAccount() {
        val script = Script(*Array(10) { "{\"choice\": 2}" })
        runApi(settings = settings, aiTransport = script) {
            val a = joinToken("ai_quota_a")
            repeat(3) { assertNotNull(json(post("/ai/move", moveReq(), a))["move"]?.jsonPrimitive?.contentOrNull) }
            val over = json(post("/ai/move", moveReq(), a))
            assertTrue(over["fallback"]!!.jsonPrimitive.boolean)
            assertTrue("用完" in over["reason"]!!.jsonPrimitive.content)
            val b = joinToken("ai_quota_b")
            assertFalse(json(post("/ai/move", moveReq(), b))["fallback"]!!.jsonPrimitive.boolean)
            // A new day starts afresh.
            env.advance(24 * 3600_000L)
            assertFalse(json(post("/ai/move", moveReq(), a))["fallback"]!!.jsonPrimitive.boolean)
        }
    }

    @Test fun refusesUnknownModelsGamesAndPositions() {
        val script = Script()
        runApi(settings = settings, aiTransport = script) {
            val token = joinToken("ai_bad")
            for (req in listOf(moveReq(m = "nope"), moveReq(game = "LUDO"), moveReq(state = "garbage"))) {
                assertTrue(json(post("/ai/move", req, token))["fallback"]!!.jsonPrimitive.boolean, req)
            }
            assertTrue(script.calls.isEmpty())
            assertEquals(HttpStatusCode.Unauthorized, post("/ai/move", moveReq()).status)
        }
    }

    @Test fun configReadsModels() {
        val s = Settings.from(mapOf(
            "ai.models" to "fast, smart",
            "ai.fast.base_url" to "https://api.example.com/v1", "ai.fast.model" to "small", "ai.fast.key" to "k1",
            "ai.smart.base_url" to "https://api.example.com/v1", "ai.smart.model" to "big", "ai.smart.assist" to "engine",
            "ai.smart.daily_limit" to "0", "ai.smart.name" to "强", "ai.smart.token_mode" to "MAX_COMPLETION_TOKENS",
        )::get)
        assertEquals(listOf("fast", "smart"), s.ai.models.map { it.id })
        assertEquals(AiAssist.TACTICS, s.ai.models[0].assist)
        assertEquals(AiAssist.ENGINE, s.ai.models[1].assist)
        assertEquals(AiTokenMode.AUTO, s.ai.models[0].tokenMode)
        assertEquals(AiTokenMode.COMPLETION, s.ai.models[1].tokenMode)
        assertEquals("强", s.ai.models[1].name)
        assertFalse("k1" in s.ai.models[0].toString())
        assertFailsWith<IllegalArgumentException> { Settings.from(mapOf("ai.models" to "x")::get) }
        assertFailsWith<IllegalArgumentException> {
            Settings.from(mapOf("ai.models" to "x", "ai.x.base_url" to "ftp://a", "ai.x.model" to "m")::get)
        }
        assertFailsWith<IllegalArgumentException> {
            Settings.from(mapOf("ai.models" to "x", "ai.x.base_url" to "https://example.invalid/v1",
                "ai.x.model" to "m", "ai.x.token_mode" to "unknown")::get)
        }
    }

    /** What the interface sends back, over a real connection. */
    @Test fun readsTheAnswerOrSaysWhatIsWrong() {
        var status = 200; var body = ""
        val web = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        web.createContext("/v1/chat/completions") { x ->
            val bytes = body.toByteArray(); x.sendResponseHeaders(status, bytes.size.toLong()); x.responseBody.use { it.write(bytes) }
        }
        web.start()
        try {
            val local = model.copy(baseUrl = "http://127.0.0.1:${web.address.port}/v1")
            fun ask() = kotlinx.coroutines.runBlocking { OpenAiTransport().complete(local, listOf(AiMessage("user", "?"))) }
            body = """{"choices":[{"message":{"content":"好"}}]}"""
            assertEquals("好", ask())
            for (odd in listOf("""{"choices":[{"message":{"content":null}}]}""", """{"choices":[{"message":{}}]}""", """{"choices":[]}""", "{}", "[]", "<html>")) {
                body = odd
                assertFailsWith<UnreadableReply>(odd) { ask() }
            }
            status = 401
            val refused = assertFailsWith<java.io.IOException> { ask() }
            assertFalse(refused is UnreadableReply)
            assertTrue("401" in refused.message!!)
        } finally { web.stop(0) }
    }

    @Test fun stepsThatNeverReachedTheModelAreNotCounted() {
        fun left(models: JsonObject) = models["models"]!!.jsonArray[0].jsonObject["remaining"]!!.jsonPrimitive.int
        val script = Script("!fail", "!fail", "随便走", "还是不选", "!down", "!empty", "!empty")
        runApi(settings = settings, aiTransport = script) {
            val token = joinToken("ai_down")
            assertTrue(json(post("/ai/move", moveReq(), token))["fallback"]!!.jsonPrimitive.boolean)
            assertEquals(3, left(json(get("/ai/models", token))), "a dead interface costs nothing")
            // It answered, however uselessly: that was a paid call.
            assertTrue(json(post("/ai/move", moveReq(), token))["fallback"]!!.jsonPrimitive.boolean)
            assertEquals(2, left(json(get("/ai/models", token))))
            assertTrue(json(post("/ai/move", moveReq(), token))["fallback"]!!.jsonPrimitive.boolean)
            assertEquals(2, left(json(get("/ai/models", token))), "nor does an address nobody answers at")
            assertTrue(json(post("/ai/move", moveReq(), token))["fallback"]!!.jsonPrimitive.boolean)
            assertEquals(1, left(json(get("/ai/models", token))), "an answer without text was still a call")
        }
    }

    @Test fun adaptsRejectedParametersAndDoesNotRetryGatewayTimeout() {
        val requests = CopyOnWriteArrayList<JsonObject>()
        val upstream = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        upstream.createContext("/v1/chat/completions") { exchange ->
            val request = exchange.requestBody.bufferedReader(Charsets.UTF_8).use {
                Json.parseToJsonElement(it.readText()).jsonObject
            }
            requests += request
            val (status, body) = when (requests.size) {
                1 -> 400 to """{"error":"unsupported parameters: max_tokens, reasoning_effort, temperature"}"""
                2 -> 200 to """{"choices":[{"message":{"content":"{\"choice\":1}"}}]}"""
                else -> 504 to "upstream-private-diagnostic"
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        upstream.start()
        try {
            val local = model.copy(baseUrl = "http://127.0.0.1:${upstream.address.port}/v1",
                temperature = 0.3, reasoningEffort = "high")
            runApi(settings = settings.copy(ai = AiSettings(listOf(local))), aiTransport = OpenAiTransport()) {
                val player = joinToken("ai_protocol")
                assertFalse(json(post("/ai/move", moveReq(), player))["fallback"]!!.jsonPrimitive.boolean)
                assertEquals(2, requests.size)
                assertEquals(local.maxTokens, requests[0]["max_tokens"]!!.jsonPrimitive.int)
                assertTrue("reasoning_effort" in requests[0] && "temperature" in requests[0])

                val result = post("/ai/move", moveReq(), player)
                assertTrue(json(result)["fallback"]!!.jsonPrimitive.boolean)
                assertTrue(json(result)["reason"]!!.jsonPrimitive.content.contains("超时"))
                assertFalse("upstream-private-diagnostic" in result.bodyAsText())
                assertEquals(3, requests.size)
                for (request in requests.drop(1)) {
                    assertEquals(local.maxTokens, request["max_completion_tokens"]!!.jsonPrimitive.int)
                    assertTrue(listOf("max_tokens", "reasoning_effort", "temperature").none { it in request })
                }
                val remaining = json(get("/ai/models", player))["models"]!!.jsonArray.single().jsonObject["remaining"]!!
                assertEquals(2, remaining.jsonPrimitive.int)
            }
        } finally { upstream.stop(0) }
    }
}
