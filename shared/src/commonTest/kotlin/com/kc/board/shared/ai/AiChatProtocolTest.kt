package com.kc.board.shared.ai

import kotlin.test.*

class AiChatProtocolTest {
    private val target = AiChatTarget("http://localhost/v1", "demo", AiTokenMode.AUTO, "high", 0.3)

    @Test fun invalidNumericFragmentsCannotChooseAnAction() {
        for (text in listOf("-1", """{"choice":-1}""", """{"choice":1e2}""", """{"choice": 2.3}""",
            """{"choice": "2.5"}""", """{"say":"2"}""", """{"choice":0010}""", """{"notchoice":1}""")) {
            assertNull(AiReply.parse(text, 5), text)
        }
        assertEquals(1, AiReply.parse("选 2", 5)?.index)
        assertEquals(2, AiReply.parse("""{"choice": "3"}""", 5)?.index)
    }

    @Test fun limitNameAndUnsupportedOptionsCanChangeTogether() {
        val protocol = AiChatProtocol()
        val old = protocol.format(target)
        assertEquals("max_tokens", old.tokenField)
        assertTrue(old.effort && old.temperature)
        val error = protocol.reject(target, old, 400,
            "Unsupported parameters: max_tokens, reasoning_effort. Use max_completion_tokens.")
        assertTrue(error.retryable)
        val adjusted = protocol.format(target)
        assertEquals(AiChatFormat("max_completion_tokens", false, true), adjusted)
        assertEquals(old, protocol.format(target.copy(model = "other")))
        assertEquals(old, protocol.format(target.copy(baseUrl = "http://localhost/v2")))
        assertEquals(old, protocol.format(target.copy(effort = "low")))
        assertTrue(protocol.reject(target, adjusted, 422, "temperature: extra_forbidden").retryable)
        assertFalse(protocol.format(target).temperature)
        assertFalse(protocol.format(target).effort)
    }

    @Test fun pinnedModeIsNeverSilentlySwitched() {
        for (mode in listOf(AiTokenMode.LEGACY, AiTokenMode.COMPLETION)) {
            val t = target.copy(mode = mode)
            val p = AiChatProtocol()
            assertEquals(mode.key, p.format(t).tokenField)
            assertFalse(p.reject(t, p.format(t), 400, "unknown parameter " + mode.key).retryable)
            assertTrue(p.reject(t, p.format(t), 400, "Unsupported parameter: reasoning_effort").retryable)
            assertFalse(p.format(t).effort)
            assertEquals(mode.key, p.format(t).tokenField)
        }
    }

    @Test fun onlyChangeExplicitlyRejectedFieldsAndShareTheRetryBudget() {
        val p = AiChatProtocol()
        val exchange = AiExchange(AiQuestion("s", "u", listOf(AiOption("f", "f"), AiOption("c", "c"))))
        val messages = exchange.start()
        for (status in listOf(401, 403, 408, 429, 504)) {
            assertFalse(p.reject(target, p.format(target), status, "unsupported parameter max_tokens").retryable)
            assertEquals(target.initial, p.format(target))
        }
        assertFalse(p.reject(target, p.format(target), 400, "max_tokens must be smaller").retryable)
        assertEquals(target.initial, p.format(target))
        val error = p.reject(target, p.format(target), 422, "Unknown field reasoning_effort")
        assertTrue(error.retryable)
        assertEquals(messages, assertIs<AiExchange.Step.Ask>(exchange.failed(error.reason, retryable = error.retryable)).messages)
        assertEquals("max_tokens", p.format(target).tokenField)
        assertIs<AiExchange.Step.GiveUp>(exchange.reply("malformed"))
    }
}
