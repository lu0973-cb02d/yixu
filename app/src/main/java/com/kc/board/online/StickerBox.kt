package com.kc.board.online

import android.content.Context
import com.kc.board.net.Stickers
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A sticker of the account: its [key] is the hash of the picture, [kind] "jpg", "png" or "gif". */
internal data class Sticker(val key: String, val kind: String, val width: Int, val height: Int)

/** The stickers the server keeps with the account. Every change answers with the whole list, the newest first. */
@OptIn(ExperimentalEncodingApi::class)
internal object OnlineStickers {
    suspend fun list(context: Context): List<Sticker> = parse(call(context, "GET", ""))

    suspend fun add(context: Context, picture: ByteArray): List<Sticker> =
        parse(call(context, "POST", "", JSONObject().put("image", withContext(Dispatchers.Default) { Base64.encode(picture) })))

    /** One that the server has already, somebody else's. */
    suspend fun add(context: Context, key: String): List<Sticker> = parse(call(context, "POST", "", JSONObject().put("key", key)))

    suspend fun remove(context: Context, keys: List<String>): List<Sticker> =
        parse(call(context, "POST", "/delete", JSONObject().put("keys", JSONArray().also { list -> keys.forEach { list.put(it) } })))

    suspend fun picture(context: Context, key: String): ByteArray {
        val image = call(context, "GET", "/$key").optString("image")
        return withContext(Dispatchers.Default) { runCatching { Base64.decode(image) }.getOrNull()?.takeIf { Stickers.key(it) == key && Stickers.look(it) != null } }
            ?: throw OnlineException("bad_sticker", "这张表情的图片坏了")
    }

    fun parse(json: JSONObject): List<Sticker> {
        val items = json.optJSONArray("items") ?: JSONArray()
        return List(items.length()) { items.optJSONObject(it) }.mapNotNull { one ->
            one?.let { Sticker(it.optString("key"), it.optString("kind"), it.optInt("width"), it.optInt("height")) }?.takeIf { Stickers.validKey(it.key) }
        }
    }

    private suspend fun call(context: Context, method: String, path: String, body: JSONObject? = null): JSONObject =
        try { OnlineApi.call(context, method, "/stickers$path", body) } catch (e: OnlineException) {
            // A server before 2.3.0 does not know the address at all.
            throw if (e.code == "not_found") OnlineException("old_server", "服务器还是旧版本，升级后才能用自己的表情", e.status) else e
        }
}

/**
 * The stickers of whoever is signed in as this phone last heard of them, and the pictures of those seen lately, one's own
 * and other people's. The list belongs to the account and goes when it signs out; the pictures are only a cache.
 */
internal object StickerBox {
    private const val FILE = "kboard-stickers"
    private const val DISK = 48 * 1024 * 1024
    private const val MEMORY = 6 * 1024 * 1024
    private val flow = MutableStateFlow<List<Sticker>?>(null)
    private var owner = 0L
    private val lately = LinkedHashMap<String, ByteArray>()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun folder(context: Context) = File(context.applicationContext.cacheDir, "stickers")

    /** One's own, the newest first; null without an account and as long as this phone has not heard of them, see [refresh]. */
    fun mine(context: Context): StateFlow<List<Sticker>?> {
        val me = AccountStore.user(context)?.id ?: 0L
        if (me != owner) {
            val p = prefs(context)
            flow.value = if (me == 0L || p.getLong("owner", 0L) != me) null else runCatching { OnlineStickers.parse(JSONObject(checkNotNull(p.getString("list", null)))) }.getOrNull()
            owner = me
        }
        return flow
    }

    suspend fun refresh(context: Context) = change(context) { OnlineStickers.list(context) }

    /** Takes a [picture] (see [Stickers.look]) into one's own. */
    suspend fun add(context: Context, picture: ByteArray) {
        withContext(Dispatchers.IO) { keep(context, Stickers.key(picture), picture) }
        change(context) { OnlineStickers.add(context, picture) }
    }

    /** Takes somebody else's sticker into one's own. */
    suspend fun collect(context: Context, key: String) = change(context) {
        try { OnlineStickers.add(context, key) } catch (e: OnlineException) {
            // Shown in a room without the server, or deleted by its owner meanwhile: this phone still has the picture.
            val picture = if (e.code == "no_sticker") withContext(Dispatchers.IO) { read(context, key) } else null
            OnlineStickers.add(context, picture ?: throw e)
        }
    }

    suspend fun remove(context: Context, keys: List<String>) = change(context) { OnlineStickers.remove(context, keys) }

    private suspend fun change(context: Context, ask: suspend () -> List<Sticker>) {
        val me = AccountStore.user(context)?.id ?: throw OnlineException("unauthorized", "加入服务器后才能用自己的表情")
        mine(context)
        val list = ask()
        // Signed out, or somebody else signed in, while the server was answering.
        if (AccountStore.user(context)?.id != me) return
        flow.value = list
        val items = JSONArray()
        for (one in list) items.put(JSONObject().put("key", one.key).put("kind", one.kind).put("width", one.width).put("height", one.height))
        prefs(context).edit().putLong("owner", me).putString("list", JSONObject().put("items", items).toString()).apply()
    }

    /** The account has signed out: nothing of its stickers stays on this phone. */
    fun forget(context: Context) {
        val known = seen(context).map { it.first }
        synchronized(this) { lately.clear() }
        flow.value = null; owner = 0L
        prefs(context).edit().clear().apply()
        for (key in known) runCatching { File(folder(context), key).delete() }
    }

    // ---- pictures ----

    /** The picture of a sticker: from this phone if it was seen here lately, otherwise from the server. */
    suspend fun picture(context: Context, key: String): ByteArray? = picture(context, key) { OnlineStickers.picture(context, it) }

    /** From this phone, or by [ask], and then kept. */
    suspend fun picture(context: Context, key: String, ask: suspend (String) -> ByteArray?): ByteArray? {
        if (!Stickers.validKey(key)) return null
        withContext(Dispatchers.IO) { read(context, key) }?.let { return it }
        val picture = try { ask(key) } catch (_: OnlineException) { null } ?: return null
        withContext(Dispatchers.IO) { keep(context, key, picture) }
        return picture
    }

    fun has(context: Context, key: String): Boolean = read(context, key) != null

    fun read(context: Context, key: String): ByteArray? {
        synchronized(this) { lately.remove(key)?.let { lately[key] = it; return it } }
        if (!Stickers.validKey(key)) return null
        val file = File(folder(context), key)
        val picture = if (file.isFile) runCatching { file.readBytes() }.getOrNull() else null
        // A write that was cut short leaves something else than what the name says, and stands in the way of the whole one.
        if (picture == null || Stickers.key(picture) != key) { runCatching { file.delete() }; return null }
        remember(key, picture)
        return picture
    }

    fun keep(context: Context, key: String, picture: ByteArray) {
        remember(key, picture)
        val folder = folder(context); val file = File(folder, key)
        if (file.isFile) return
        runCatching { folder.mkdirs(); file.writeBytes(picture) }.onFailure { runCatching { file.delete() }; return }
        synchronized(this) {
            // The oldest go first; one's own are no exception, the server has them.
            val all = (seen(context).filter { it.first != key } + (key to picture.size)).toMutableList()
            while (all.size > 1 && all.sumOf { it.second } > DISK) runCatching { File(folder, all.removeAt(0).first).delete() }
            prefs(context).edit().putString("seen", all.joinToString(",") { "${it.first}:${it.second}" }).apply()
        }
    }

    private fun seen(context: Context): List<Pair<String, Int>> = (prefs(context).getString("seen", "") ?: "").split(',').mapNotNull { one ->
        val key = one.substringBefore(':')
        one.substringAfter(':', "").toIntOrNull()?.takeIf { Stickers.validKey(key) }?.let { key to it }
    }

    private fun remember(key: String, picture: ByteArray) = synchronized(this) {
        lately.remove(key); lately[key] = picture
        while (lately.size > 1 && lately.values.sumOf { it.size } > MEMORY) lately.remove(lately.keys.first())
    }
}
