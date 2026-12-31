package com.kc.board.shared.ai

import kotlin.concurrent.Volatile

/** Manual choices are useful for gateways that return a generic 400 without naming the field. */
enum class AiTokenMode(val key: String, val title: String) {
    AUTO("auto", "自动"),
    LEGACY("max_tokens", "传统"),
    COMPLETION("max_completion_tokens", "新版");

    companion object {
        fun of(key: String?): AiTokenMode = entries.firstOrNull { it.key == key } ?: AUTO
        val titles = entries.map { it.title }
        const val HELP = "传统用 max_tokens，新版用 max_completion_tokens。自动模式会在接口明确拒绝参数时切换。"
        const val EFFORT_HELP = "不指定时使用模型默认值。若接口不支持思考强度，会省略该参数再试。每步最多重试一次，超时直接由内置电脑代走。"
    }
}

/** Capabilities, never credentials. Keep the token limit even when a provider rejects its spelling. */
data class AiChatFormat(
    val tokenField: String,
    val effort: Boolean,
    val temperature: Boolean,
) {
    /** Inspect a bounded diagnostic only on a parameter error. Never echo a provider body into a log or the UI. */
    fun adjusted(status: Int, diagnostic: String, automatic: Boolean): AiChatFormat? {
        if (status != 400 && status != 422) return null
        val detail = diagnostic.take(4096).lowercase()
        if (unsupported.none { it in detail }) return null
        val other = if (tokenField == AiTokenMode.LEGACY.key) AiTokenMode.COMPLETION.key else AiTokenMode.LEGACY.key
        val changeLimit = automatic && (tokenField in detail ||
            (other in detail && ("required" in detail || "please use" in detail)))
        val next = copy(
            tokenField = if (changeLimit) other else tokenField,
            effort = effort && "reasoning_effort" !in detail,
            temperature = temperature && "temperature" !in detail,
        )
        return next.takeUnless { it == this }
    }

    companion object {
        private val unsupported = listOf(
            "unsupported", "not supported", "does not support", "doesn't support", "not allowed", "not permitted",
            "not recognized", "unrecognized", "unknown parameter", "unknown field", "unexpected keyword",
            "extra_forbidden", "extra inputs are not permitted", "please use", "field required", "不支持", "未知参数",
        )
    }
}

data class AiChatTarget(
    val baseUrl: String, val model: String, val mode: AiTokenMode, val effort: String, val temperature: Double? = null,
) {
    val initial get() = AiChatFormat(
        if (mode == AiTokenMode.COMPLETION) mode.key else AiTokenMode.LEGACY.key,
        effort.isNotEmpty(), temperature != null,
    )

    override fun toString() = "AiChatTarget($mode)"
}

/**
 * Small process-local capability cache. One request per call: any correction uses the SAME single
 * retry as bad answers and transient failures. Losing an unrelated concurrent hint only costs a new probe.
 */
class AiChatProtocol {
    @Volatile private var hints = emptyMap<AiChatTarget, AiChatFormat>()

    fun format(target: AiChatTarget): AiChatFormat = hints[target] ?: target.initial

    fun reject(target: AiChatTarget, sent: AiChatFormat, status: Int, diagnostic: String): AiHttpFailure {
        val next = sent.adjusted(status, diagnostic, target.mode == AiTokenMode.AUTO)
        if (next != null) {
            val before = hints
            // Retain only derived flags, no error text, answers, keys or conversations.
            hints = (if (before.size >= 64 && target !in before) emptyMap() else before) + (target to next)
        }
        return AiHttpFailure(status, next != null)
    }
}

/** No retry on request timeouts, invalid credentials, rate limiting or unrecognised client errors. */
class AiHttpFailure(val status: Int, adjusted: Boolean) {
    val timedOut = status == 408 || status == 504
    val retryable = !timedOut && (adjusted || status in 500..599)
    val reason = when {
        timedOut -> "模型接口响应超时"
        status == 401 || status == 403 -> "模型接口拒绝授权（$status）"
        status == 429 -> "模型接口请求过多（429）"
        status == 400 || status == 422 -> "模型接口不接受当前参数（$status），请检查令牌上限格式和思考强度"
        else -> "模型接口返回 $status"
    }
}
