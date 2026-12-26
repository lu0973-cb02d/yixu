package com.kc.board.server

import com.kc.board.net.Stickers
import io.ktor.http.HttpStatusCode
import java.util.Base64
import kotlinx.serialization.Serializable

/** A sticker as an account has it; the bytes themselves are fetched one by one. */
data class StickerRow(val key: String, val kind: String, val width: Int, val height: Int, val size: Int)

/** What came of giving somebody a sticker; [UNKNOWN]: the server has no such file and got none. */
enum class StickerAdded { DONE, UNKNOWN, FULL, NO_ROOM }

@Serializable data class StickerDto(val key: String, val kind: String, val width: Int, val height: Int, val size: Int)

@Serializable data class StickersResp(val items: List<StickerDto>, val limit: Int = Stickers.LIMIT)

/** [image]: a picture file in Base64; or the [key] of one that the server has already, somebody else's for instance. */
@Serializable data class AddStickerReq(val image: String? = null, val key: String? = null)

@Serializable data class RemoveStickersReq(val keys: List<String> = emptyList())

@Serializable data class StickerFileResp(val key: String, val kind: String, val image: String)

/** Pictures people keep with their account to say something with, see [Stickers]. */
class StickerService(private val db: Database, private val clock: () -> Long, private val room: Long = ROOM) {
    fun list(user: UserRow) = StickersResp(db.stickers(user.id).map { StickerDto(it.key, it.kind, it.width, it.height, it.size) })

    fun add(user: UserRow, req: AddStickerReq): StickersResp {
        val bytes = req.image?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() ?: throw badRequest("bad_sticker", UNFIT) }
        val file = bytes?.let { data ->
            val look = Stickers.look(data) ?: throw badRequest("bad_sticker", UNFIT)
            StickerRow(Stickers.key(data), look.kind.code, look.width, look.height, data.size)
        }
        val key = file?.key ?: req.key?.takeIf(Stickers::validKey) ?: throw badRequest("bad_sticker", UNFIT)
        when (db.addSticker(user.id, file, bytes, key, clock(), Stickers.LIMIT, room)) {
            StickerAdded.DONE -> Unit
            StickerAdded.UNKNOWN -> throw ApiException(HttpStatusCode.NotFound, "no_sticker", "这张表情已经被删掉了")
            StickerAdded.FULL -> throw ApiException(HttpStatusCode.Conflict, "stickers_full", "表情包满了，最多 ${Stickers.LIMIT} 张，先删掉几张再加")
            StickerAdded.NO_ROOM -> throw ApiException(HttpStatusCode.InsufficientStorage, "no_room", "服务器存表情的空间用完了，请告诉服务器的主人")
        }
        return list(user)
    }

    fun remove(user: UserRow, req: RemoveStickersReq): StickersResp {
        db.removeStickers(user.id, req.keys.filter(Stickers::validKey).take(Stickers.LIMIT))
        return list(user)
    }

    /** Whoever is signed in may have a picture they know the key of: it is shown to everybody in a room. */
    fun file(key: String): StickerFileResp {
        val bytes = key.takeIf(Stickers::validKey)?.let(db::stickerFile) ?: throw ApiException(HttpStatusCode.NotFound, "no_sticker", "这张表情已经被删掉了")
        return StickerFileResp(key, Stickers.look(bytes)?.kind?.code.orEmpty(), Base64.getEncoder().encodeToString(bytes))
    }

    companion object {
        private const val UNFIT = "这张图片不能用作表情，请换一张"
        /** For the stickers of everybody together; the database is copied every night, a fortnight of copies is kept. */
        const val ROOM = 512L * 1024 * 1024
        /** A picture of the largest size in Base64, every sign of which may come as two (Android writes "/" as "\/"), and what stands around it. */
        const val MAX_BODY = Stickers.MAX_BYTES / 3 * 8 + 1024
    }
}
