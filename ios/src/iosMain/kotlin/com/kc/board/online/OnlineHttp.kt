package com.kc.board.online

import android.content.Context
import com.kc.board.net.Sha256
import java.util.concurrent.TimeUnit
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import okhttp3.OkHttpClient
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.timeZoneForSecondsFromGMT

/** What a pinned server's certificate has to satisfy: the key is the pinned one and today is within its dates. */
internal object ServerCertificate {
    /** Null when [certificate] (DER) is fine at [now] (yyyyMMddHHmmss, UTC), else why not. */
    fun problem(certificate: ByteArray?, pin: String, now: String): String? {
        val read = runCatching { read(certificate ?: return "empty chain") }.getOrNull() ?: return "unreadable certificate"
        return when {
            now < read.from || now > read.until -> "certificate is out of date"
            fingerprint(read.key) != pin -> "server key does not match the pinned fingerprint"
            else -> null
        }
    }

    fun now(): String = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
        timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
        dateFormat = "yyyyMMddHHmmss"
    }.stringFromDate(NSDate())

    @OptIn(ExperimentalEncodingApi::class)
    fun fingerprint(key: ByteArray): String = Base64.encode(Sha256.digest(key))

    class Read(val from: String, val until: String, val key: ByteArray)

    /** Walks Certificate → TBSCertificate: [version] serial algorithm issuer validity subject subjectPublicKeyInfo. */
    fun read(der: ByteArray): Read {
        val inner = Der(der).enter(0x30).enter(0x30)
        if (inner.tag() == 0xA0) inner.skip()
        repeat(3) { inner.skip() }
        val dates = inner.enter(0x30)
        val from = dates.time(); val until = dates.time()
        inner.skip()
        return Read(from, until, inner.whole(0x30))
    }

    private class Der(private val data: ByteArray, private var at: Int = 0, private val end: Int = data.size) {
        fun tag(): Int { require(at < end); return data[at].toInt() and 255 }
        /** Start and end of the element's content. */
        private fun content(): IntRange {
            require(at + 2 <= end)
            var p = at + 1
            var size = data[p++].toInt() and 255
            if (size >= 0x80) {
                val n = size and 0x7f
                require(n in 1..3 && p + n <= end)
                size = 0
                repeat(n) { size = (size shl 8) or (data[p++].toInt() and 255) }
            }
            require(p + size <= end)
            return p until p + size
        }
        fun enter(tag: Int): Der { require(tag() == tag); val c = content(); at = c.last + 1; return Der(data, c.first, c.last + 1) }
        fun skip() { at = content().last + 1 }
        fun whole(tag: Int): ByteArray { require(tag() == tag); val start = at; skip(); return data.copyOfRange(start, at) }
        fun time(): String {
            val kind = tag(); val c = content(); at = c.last + 1
            val text = data.copyOfRange(c.first, c.last + 1).decodeToString()
            require(text.endsWith('Z') && text.dropLast(1).all { it in '0'..'9' })
            return when (kind) {
                0x17 -> { require(text.length == 13); (if (text.take(2).toInt() >= 50) "19" else "20") + text.dropLast(1) }
                0x18 -> { require(text.length == 15); text.dropLast(1) }
                else -> throw IllegalArgumentException("not a date")
            }
        }
    }
}

/** One shared client for the API and the game WebSocket, rebuilt when the server setting changes. */
internal object OnlineHttp {
    @Volatile private var cached: Pair<String, OkHttpClient>? = null

    fun client(context: Context): OkHttpClient {
        val dev = ServerConfig.devServer(context)
        val server = if (dev == null) ServerConfig.server(context) else null
        val key = dev ?: server?.toString().orEmpty()
        cached?.let { (k, client) -> if (k == key) return client }
        return build(server).also { cached = key to it }
    }

    /** Also used to test a server before saving it. */
    fun build(server: ServerAddress?): OkHttpClient = OkHttpClient.Builder()
        .readTimeout(20, TimeUnit.SECONDS)
        // The server pings every 20 s; this detects a dead connection from our side too.
        .pingInterval(25, TimeUnit.SECONDS)
        .apply { server?.pin?.let { pinned(server.host, it) } }
        .build()
}
