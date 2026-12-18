package com.kc.board.online

import android.content.Context
import com.kc.board.shared.table.TableGame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// No accounts and no AI models in this trial build: nobody is signed in and no game offers a model.

internal data class OnlineUser(val id: Long, val username: String, val nickname: String, val avatar: Int, val photo: String? = null)
internal class OnlineException(val code: String, message: String, val status: Int = 0) : Exception(message)

internal object AccountStore {
    private val nobody = MutableStateFlow<OnlineUser?>(null)
    fun userFlow(@Suppress("UNUSED_PARAMETER") context: Context): StateFlow<OnlineUser?> = nobody
}

internal object AccountApi { suspend fun syncFace(@Suppress("UNUSED_PARAMETER") context: Context) {} }

@Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
internal object AiOpponents {
    private const val LATER = "苹果试装版还没有 AI 模型"
    val supported = emptySet<TableGame>()
    val serverCache = emptyList<ServerAiModel>()
    val serverAdmin = false
    fun localModels(context: Context) = emptyList<LocalAiModel>()
    fun check(name: String, baseUrl: String, model: String): String? = LATER
    fun saveLocal(context: Context, model: LocalAiModel, key: String?) = model
    fun deleteLocal(context: Context, id: String) {}
    fun hasKey(context: Context, id: String) = false
    suspend fun serverModels(context: Context) = emptyList<ServerAiModel>()
    suspend fun adminModels(context: Context) = emptyList<ServerAiAdminModel>()
    suspend fun adminSave(context: Context, m: ServerAiAdminModel, key: String?) = emptyList<ServerAiAdminModel>()
    suspend fun adminDelete(context: Context, id: String) = emptyList<ServerAiAdminModel>()
    suspend fun adminTest(context: Context, m: ServerAiAdminModel, key: String?) = false to LATER
    fun brains(context: Context, server: List<ServerAiModel>) = emptyList<AiBrain>()
    suspend fun decide(context: Context, brain: AiBrain, game: TableGame, state: String): AiAnswer = AiAnswer.Fallback(LATER)
    suspend fun test(context: Context, model: LocalAiModel, key: String?): String? = LATER
}
