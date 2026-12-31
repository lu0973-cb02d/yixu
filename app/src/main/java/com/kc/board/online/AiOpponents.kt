package com.kc.board.online

import android.content.Context
import androidx.core.content.edit
import com.kc.board.shared.ai.*
import com.kc.board.shared.table.TableGame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object AiOpponents {
    private const val PREFS = "kboard.ai"

    val supported = setOf(TableGame.XIANGQI) + DealQuestion.games

    // ---------------------------------------------------------------- local models

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun localModels(context: Context): List<LocalAiModel> {
        val array = runCatching { JSONArray(prefs(context).getString("models", "[]")) }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            LocalAiModel(
                o.optString("id").ifEmpty { return@mapNotNull null }, o.optString("name"), o.optString("baseUrl"), o.optString("model"),
                AiAssist.of(o.optString("assist")), o.optInt("timeout", 40).coerceIn(5, 300), o.optInt("maxTokens", 800).coerceIn(16, 32000),
                AiThinking.of(o.optString("reasoning")), AiTokenMode.of(o.optString("tokenMode")),
            )
        }
    }

    private fun saveModels(context: Context, models: List<LocalAiModel>) {
        val array = JSONArray()
        models.forEach { m ->
            array.put(JSONObject().put("id", m.id).put("name", m.name).put("baseUrl", m.baseUrl).put("model", m.model)
                .put("assist", m.assist.key).put("timeout", m.timeoutSeconds).put("maxTokens", m.maxTokens)
                .put("reasoning", m.reasoningEffort).put("tokenMode", m.tokenMode.key))
        }
        prefs(context).edit().putString("models", array.toString()).apply()
    }

    /** Problems with a configuration the player typed, or null when it can be saved. */
    fun check(name: String, baseUrl: String, model: String): String? = when {
        name.isBlank() -> "请填写名称"
        !baseUrl.trim().startsWith("https://") -> "接口地址需以 https:// 开头（例如 https://api.example.com/v1）"
        runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull().isNullOrEmpty() -> "接口地址无效"
        model.isBlank() -> "请填写模型名"
        else -> null
    }

    /** Saves [model] (new when its id is blank); [key] null keeps the stored key, "" removes it. */
    fun saveLocal(context: Context, model: LocalAiModel, key: String?): LocalAiModel {
        val m = model.copy(id = model.id.ifEmpty { UUID.randomUUID().toString().take(8) }, name = model.name.trim(),
            baseUrl = model.baseUrl.trim().trimEnd('/'), model = model.model.trim())
        val old = localModels(context)
        saveModels(context, if (old.any { it.id == m.id }) old.map { if (it.id == m.id) m else it } else old + m)
        if (key != null) {
            if (key.isBlank()) prefs(context).edit().remove("key.${m.id}").apply()
            else prefs(context).edit().putString("key.${m.id}", AiKeySeal.encrypt(key.trim())).apply()
        }
        return m
    }

    fun deleteLocal(context: Context, id: String) {
        saveModels(context, localModels(context).filter { it.id != id })
        prefs(context).edit().remove("key.$id").apply()
    }

    fun hasKey(context: Context, id: String) = prefs(context).contains("key.$id")

    private fun key(context: Context, id: String): String? =
        prefs(context).getString("key.$id", null)?.let { runCatching { AiKeySeal.decrypt(it) }.getOrNull() }

    // ---------------------------------------------------------------- server models

    @Volatile private var serverList: List<ServerAiModel>? = null

    /**
     * The server's models as last seen, kept on the phone: a setup sheet opens with all its rows at once instead of
     * growing when the server answers. [serverModels] brings it up to date.
     */
    fun knownServerModels(context: Context): List<ServerAiModel> = serverList
        ?: decodeServerModels(prefs(context).getString("serverModels", null)).also { serverList = it }

    internal fun encodeServerModels(models: List<ServerAiModel>): String = JSONArray().also { array ->
        models.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("assist", it.assist.key).put("timeout", it.timeoutSeconds)) }
    }.toString()

    internal fun decodeServerModels(text: String?): List<ServerAiModel> {
        val array = runCatching { JSONArray(text ?: "[]") }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter { it.optString("id").isNotEmpty() }
            .map { ServerAiModel(it.optString("id"), it.optString("name"), AiAssist.of(it.optString("assist")), null, it.optInt("timeout", 40).coerceIn(5, 300)) }
    }

    /** Whether the signed-in account may manage the server's models (server.conf `ai.admins`). */
    @Volatile var serverAdmin: Boolean = false
        private set

    fun forgetServer(context: Context) {
        serverList = null
        serverAdmin = false
        prefs(context).edit { remove("serverModels") }
    }

    /** The signed-in server's models; empty when not signed in or the server offers none. */
    suspend fun serverModels(context: Context): List<ServerAiModel> {
        val auth = AccountStore.token(context) ?: return emptyList()
        val json = try {
            OnlineApi.call(context, "GET", "/ai/models")
        } catch (_: OnlineException) {
            return if (auth == AccountStore.token(context)) knownServerModels(context) else emptyList()
        }
        if (auth != AccountStore.token(context)) return emptyList()
        serverAdmin = json.optBoolean("admin", false)
        val array = json.optJSONArray("models") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i) }.map {
            ServerAiModel(it.optString("id"), it.optString("name"), AiAssist.of(it.optString("assist")), it.optInt("remaining", -1),
                it.optInt("timeoutSeconds", 40).coerceIn(5, 300))
        }.also { latest ->
            serverList = latest.map { it.copy(remaining = null) }
            prefs(context).edit { putString("serverModels", encodeServerModels(latest)) }
        }
    }

    // The administrator's calls throw OnlineException with the server's message (e.g. a field it refuses).

    private fun adminList(json: JSONObject): List<ServerAiAdminModel> {
        val array = json.optJSONArray("models") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i) }.map {
            ServerAiAdminModel(
                it.optString("id"), it.optString("name"), it.optString("baseUrl"), it.optString("model"), it.optBoolean("hasKey"),
                AiAssist.of(it.optString("assist")), it.optInt("dailyLimit", 500), it.optInt("timeoutSeconds", 40),
                it.optInt("maxTokens", 800), it.optBoolean("editable", true),
                AiThinking.of(it.optString("reasoningEffort")), AiTokenMode.of(it.optString("tokenMode")),
            )
        }
    }

    private fun adminForm(m: ServerAiAdminModel, key: String?) = JSONObject().apply {
        put("name", m.name.trim()); put("baseUrl", m.baseUrl.trim()); put("model", m.model.trim())
        key?.trim()?.takeIf { it.isNotEmpty() }?.let { put("key", it) }
        put("assist", m.assist.key); put("dailyLimit", m.dailyLimit); put("timeoutSeconds", m.timeoutSeconds); put("maxTokens", m.maxTokens)
        put("reasoningEffort", m.reasoningEffort); put("tokenMode", m.tokenMode.key)
    }

    suspend fun adminModels(context: Context): List<ServerAiAdminModel> =
        adminList(OnlineApi.call(context, "GET", "/ai/admin/models"))

    /** Adds ([ServerAiAdminModel.id] empty) or changes a server model; a blank [key] keeps the saved one. */
    suspend fun adminSave(context: Context, m: ServerAiAdminModel, key: String?): List<ServerAiAdminModel> =
        adminList(OnlineApi.call(context, "POST", if (m.id.isEmpty()) "/ai/admin/models" else "/ai/admin/models/${m.id}", adminForm(m, key)))

    suspend fun adminDelete(context: Context, id: String): List<ServerAiAdminModel> =
        adminList(OnlineApi.call(context, "POST", "/ai/admin/models/$id/delete"))

    /** The server asks the model about an opening position; returns (ok, what happened). */
    suspend fun adminTest(context: Context, m: ServerAiAdminModel, key: String?): Pair<Boolean, String> {
        val body = JSONObject().apply { if (m.id.isNotEmpty()) put("id", m.id); put("model", adminForm(m, key)) }
        val r = OnlineApi.call(context, "POST", "/ai/admin/test", body, readTimeoutSeconds = m.timeoutSeconds * 2 + 20)
        return r.optBoolean("ok") to r.optString("message")
    }

    /** Every model the player can pick right now, server ones first. */
    fun brains(context: Context, server: List<ServerAiModel>): List<AiBrain> =
        server.map { AiBrain("s:${it.id}", it.name) } + localModels(context).map { AiBrain("l:${it.id}", it.name) }

    // ---------------------------------------------------------------- deciding

    private val http by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).build() }
    private val protocol = AiChatProtocol()
    private class UpstreamHttpError(val failure: AiHttpFailure) : java.io.IOException(failure.reason)
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    /**
     * Asks [brain] for [game]: [state] is the encoded xiangqi session or the seat's encoded deal view.
     * Never throws; every failure becomes a [AiAnswer.Fallback] with a short reason for the player.
     */
    suspend fun decide(context: Context, brain: AiBrain, game: TableGame, state: String): AiAnswer = withContext(Dispatchers.IO) {
        try {
            when {
                brain.id.startsWith("s:") -> viaServer(context, brain.id.substring(2), game, state)
                brain.id.startsWith("l:") -> {
                    val model = localModels(context).firstOrNull { it.id == brain.id.substring(2) }
                        ?: return@withContext AiAnswer.Fallback("找不到 AI 配置「${brain.name}」")
                    direct(context, model, game, state)
                }
                else -> AiAnswer.Fallback("未选择 AI")
            }
        } catch (e: OnlineException) {
            AiAnswer.Fallback(e.message ?: "无法连接服务器")
        } catch (e: Exception) {
            AiAnswer.Fallback("AI 调用失败")
        }
    }

    private suspend fun viaServer(context: Context, id: String, game: TableGame, state: String): AiAnswer {
        val model = knownServerModels(context).firstOrNull { it.id == id } ?: ServerAiModel(id, "", AiAssist.TACTICS, -1)
        val json = OnlineApi.call(context, "POST", "/ai/move", JSONObject().put("model", id).put("game", game.name).put("state", state),
            readTimeoutSeconds = model.answerSeconds)
        val move = json.optString("move").takeIf { !json.optBoolean("fallback") && it.isNotEmpty() }
            ?: return AiAnswer.Fallback(json.optString("reason").ifEmpty { "AI 没有给出着法" })
        // JSONObject.optString turns a JSON null into the word "null": a model that said nothing is no remark.
        val say = if (json.isNull("say")) null else json.optString("say").trim().takeIf { it.isNotEmpty() && it != "null" }
        return AiAnswer.Move(move, say)
    }

    fun question(game: TableGame, state: String, assist: AiAssist): AiQuestion? = when (game) {
        TableGame.XIANGQI -> XiangqiQuestion.build(state, assist)
        in DealQuestion.games -> DealQuestion.build(game, state, assist)
        else -> null
    }

    private suspend fun direct(context: Context, model: LocalAiModel, game: TableGame, state: String): AiAnswer {
        val question = question(game, state, model.assist) ?: return AiAnswer.Fallback("局面无法识别")
        question.obvious?.let { return AiAnswer.Move(it.move, null) }
        val key = key(context, model.id)
        return ask(model, key, question)
    }

    private suspend fun ask(model: LocalAiModel, key: String?, question: AiQuestion): AiAnswer {
        val exchange = AiExchange(question)
        var messages = exchange.start()
        while (true) {
            // An undone or abandoned move must not go on asking at the player's cost.
            currentCoroutineContext().ensureActive()
            val step = try {
                exchange.reply(complete(model, key, messages))
            } catch (e: java.io.IOException) {
                val http = (e as? UpstreamHttpError)?.failure
                exchange.failed(aiFailure(e), timedOut = e is java.io.InterruptedIOException || http?.timedOut == true,
                    retryable = http?.retryable != false)
            }
            when (step) {
                is AiExchange.Step.Chosen -> return AiAnswer.Move(step.choice.option.move, step.choice.say)
                is AiExchange.Step.GiveUp -> return AiAnswer.Fallback(step.reason)
                is AiExchange.Step.Ask -> messages = step.messages
            }
        }
    }

    /** What a chat completion asks; the messages always go along, whether or not a thinking effort is set. */
    private fun LocalAiModel.target() = AiChatTarget(baseUrl.trimEnd('/'), model, tokenMode, reasoningEffort)

    internal fun chatBody(model: LocalAiModel, messages: List<AiMessage>, format: AiChatFormat = model.target().initial): JSONObject {
        val body = JSONObject().put("model", model.model).put(format.tokenField, model.maxTokens).put("stream", false)
        if (format.effort) body.put("reasoning_effort", model.reasoningEffort)
        return body.put("messages", JSONArray().apply { messages.forEach { put(JSONObject().put("role", it.role).put("content", it.content)) } })
    }

    /** One OpenAI-compatible chat completion; the key goes only to the address the player configured. */
    fun complete(model: LocalAiModel, key: String?, messages: List<AiMessage>): String {
        val target = model.target()
        val format = protocol.format(target)
        val body = chatBody(model, messages, format)
        val request = Request.Builder().url(model.baseUrl.trimEnd('/') + "/chat/completions")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .apply { if (!key.isNullOrEmpty()) header("Authorization", "Bearer $key") }
            .build()
        val client = http.newBuilder().callTimeout(model.timeoutSeconds.toLong(), TimeUnit.SECONDS).readTimeout(model.timeoutSeconds.toLong(), TimeUnit.SECONDS).build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw UpstreamHttpError(protocol.reject(target, format, resp.code, text))
            return runCatching {
                JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").opt("content") as? String
            }.getOrNull() ?: throw java.io.IOException("接口回复格式不对")
        }
    }

    /** A quick test of a configuration: asks a trivial question, returns null on success or what went wrong. */
    suspend fun test(context: Context, model: LocalAiModel, key: String?): String? = withContext(Dispatchers.IO) {
        val useKey = key?.takeIf { it.isNotBlank() }?.trim() ?: key(context, model.id)
        try {
            val check = AiQuestion("只回复一行 JSON：{\"choice\": 选项编号}", "1. 红\n2. 蓝\n请选择一项。",
                listOf(AiOption("1", "红"), AiOption("2", "蓝")))
            when (val reply = ask(model, useKey, check)) {
                is AiAnswer.Move -> null
                is AiAnswer.Fallback -> reply.reason
            }
        } catch (e: Exception) {
            aiFailure(e)
        }
    }
}

/** A network failure in words a player understands (the platform's messages are English and technical). */
internal fun aiFailure(e: Throwable): String = when (e) {
    is java.net.UnknownHostException -> "找不到这个接口地址（域名无法解析）"
    is java.io.InterruptedIOException -> "模型接口响应超时"
    is java.net.ConnectException -> "连不上模型接口"
    is javax.net.ssl.SSLException -> "接口的 HTTPS 证书校验失败"
    else -> e.message?.takeIf { m -> m.any { it.code > 0x2E80 } } ?: "模型接口调用失败"
}
