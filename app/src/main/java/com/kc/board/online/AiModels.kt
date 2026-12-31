package com.kc.board.online

import com.kc.board.shared.ai.*

/** A model configured on this phone: an OpenAI-compatible endpoint. Its key is kept apart, encrypted. */
internal data class LocalAiModel(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val assist: AiAssist = AiAssist.TACTICS,
    val timeoutSeconds: Int = 40,
    val maxTokens: Int = 800,
    /** [com.kc.board.shared.ai.AiThinking] key; "" sends none. */
    val reasoningEffort: String = "",
    val tokenMode: AiTokenMode = AiTokenMode.AUTO,
)

/** A model offered by the signed-in server, with today's remaining decisions (-1 = no limit, null = cached metadata only). */
internal data class ServerAiModel(
    val id: String, val name: String, val assist: AiAssist, val remaining: Int?,
    /** How long the server lets one call of this model take; servers before 2.1.2 do not say. */
    val timeoutSeconds: Int = 40,
) {
    /** A step is at most two calls; giving up before the server does would throw a paid answer away. */
    val answerSeconds: Int get() = timeoutSeconds * 2 + 20
}

/** A server model as its AI administrator edits it; the key itself never comes back from the server. */
internal data class ServerAiAdminModel(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val hasKey: Boolean = false,
    val assist: AiAssist = AiAssist.TACTICS,
    val dailyLimit: Int = 500,
    val timeoutSeconds: Int = 40,
    val maxTokens: Int = 800,
    /** False for models in the server's configuration file. */
    val editable: Boolean = true,
    val reasoningEffort: String = "",
    val tokenMode: AiTokenMode = AiTokenMode.AUTO,
)

/** Who plays the computer seats: [id] is "" for the built-in computer, "s:<id>" for a server model, "l:<id>" for a local one. */
internal data class AiBrain(val id: String, val name: String) {
    val builtIn: Boolean get() = id.isEmpty()
    companion object { val BUILT_IN = AiBrain("", "内置电脑") }
}

/** The outcome of asking a model: a move in the game's own encoding, or why the built-in computer must play. */
internal sealed interface AiAnswer {
    data class Move(val move: String, val say: String?) : AiAnswer
    data class Fallback(val reason: String) : AiAnswer
}
