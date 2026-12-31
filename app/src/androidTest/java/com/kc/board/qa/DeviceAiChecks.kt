package com.kc.board.qa

import android.content.Context
import com.kc.board.BuildConfig
import com.kc.board.online.AiOpponents
import com.kc.board.online.LocalAiModel
import com.kc.board.online.ServerAiModel
import com.kc.board.shared.ai.AiAssist
import com.kc.board.shared.ai.AiTokenMode
import kotlinx.coroutines.runBlocking

/**
 * Instrumentation only. ADB reverses an emulator loopback port to the fixture on the test PC.
 * Do not allow a supplied hostname or a saved credential. HTTPS remains mandatory in the UI.
 */
internal fun verifyDirectAi(context: Context, port: Int) {
    check(BuildConfig.DEBUG && port in 1024..65535)
    val endpoint = "http://127.0.0.1:$port/v1"
    check(AiOpponents.check("test", endpoint, "local") != null)
    val accountModel = ServerAiModel("fixture", "Orbit", AiAssist.TACTICS, 27, 5)
    val cached = AiOpponents.decodeServerModels(AiOpponents.encodeServerModels(listOf(accountModel)))
    check(cached.single() == accountModel.copy(remaining = null))
    val initial = LocalAiModel("", "test", endpoint, "qa-direct", timeoutSeconds = 5, maxTokens = 512, reasoningEffort = "high")
    val forced = AiOpponents.saveLocal(context, initial.copy(tokenMode = AiTokenMode.COMPLETION), null)
    check(AiOpponents.localModels(context).single { it.id == forced.id } == forced)
    check(!AiOpponents.hasKey(context, forced.id))
    runBlocking {
        // Auto switches limit field and omits unsupported reasoning, then remembers the result.
        repeat(2) {
            val failure = AiOpponents.test(context, initial, null)
            check(failure == null) {
                // Only expose a known failure category, never include an upstream body or input.
                when (failure) {
                    "模型接口响应超时" -> "direct-timeout"
                    "连不上模型接口" -> "direct-connect"
                    else -> "direct-reply"
                }
            }
        }
        check(AiOpponents.test(context, forced.copy(model = "qa-manual", reasoningEffort = ""), null) == null)
        val slow = AiOpponents.test(context, initial.copy(model = "qa-slow"), null)
        check(slow?.contains("超时") == true)
    }
    AiOpponents.deleteLocal(context, forced.id)
    check(AiOpponents.localModels(context).none { it.id == forced.id })
}
