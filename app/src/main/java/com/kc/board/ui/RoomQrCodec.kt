package com.kc.board.ui

import com.kc.board.net.LanEndpoint
import com.kc.board.net.NearbyTransport
import java.net.URLDecoder
import java.net.URLEncoder

internal data class RoomInvite(val code: String, val transport: NearbyTransport? = null, val instance: String = "",
                              val endpoint: LanEndpoint? = null) {
    init {
        require(code.matches(Regex("[0-9]{4}")) || endpoint != null && code.isEmpty() && instance.isEmpty())
        require(endpoint == null || transport == NearbyTransport.LAN)
        require(if (instance.isEmpty()) transport == null || endpoint != null
                else transport != null && instance.matches(Regex("[a-f0-9]{14}")))
    }

    val link: String get() {
        val target = endpoint?.let { URLEncoder.encode(it.address, "UTF-8") }
        val prefix = "kboard://room/"
        if (transport == null) return prefix + code
        if (instance.isEmpty()) return prefix + "direct?endpoint=" + target + if (code.isEmpty()) "" else "&code=" + code
        val path = prefix + code + "/" + when (transport) {
            NearbyTransport.LAN -> "lan"
            NearbyTransport.BLE -> "ble"
            NearbyTransport.INTERNET -> "net"
        } + "/" + instance
        return if (target == null) path else path + "?endpoint=" + target
    }

    /** Digits locate a legacy invitation. A current invitation also identifies one transport and one table. */
    fun matches(actualCode: String, actualTransport: NearbyTransport, actualInstance: String): Boolean =
        code == actualCode && (transport == null || (transport == actualTransport && instance == actualInstance))
}

internal object RoomQrCodec {
    private const val PREFIX = "kboard://room/"
    private val legacy = Regex("[0-9]{4}")
    private val scoped = Regex("([0-9]{4})/(lan|ble|net)/([a-f0-9]{14})")
    private val direct = Regex("""direct\?endpoint=([^&#?]+)(?:&code=([0-9]{4}))?""")
    private val encodedEndpoint = Regex("""endpoint=([^&#?]+)""")
    private val oldToken = Regex("[A-Za-z0-9]{8}")
    // A legacy credential is flat JSON: a name, then a text, a whole number or null.
    private val fieldName = Regex("""\s*"([a-zA-Z][a-zA-Z0-9_]*)"\s*:\s*""")
    private val plainValue = Regex("""-?(?:0|[1-9][0-9]*)|null""")
    private const val SPACES = " \t\n\u000B\u000C\r"

    /**
     * Where the JSON text whose opening quote is at [from] ends, or -1. Nicknames may contain escaped quotes or Unicode. Read by
     * hand: a pattern for it goes several calls deeper per letter on the iPhone, and somebody else's long code ended the app.
     */
    private fun textEnd(json: String, from: Int): Int {
        var at = from + 1
        while (at < json.length) {
            val letter = json[at]
            when {
                letter == '"' -> return at
                letter == '\\' -> at += when (json.getOrNull(at + 1)) {
                    '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> 2
                    'u' -> if (at + 6 <= json.length && (at + 2 until at + 6).all { json[it] in "0123456789abcdefABCDEF" }) 6 else return -1
                    else -> return -1
                }
                letter < ' ' -> return -1
                else -> at++
            }
        }
        return -1
    }

    private fun endpoint(value: String): LanEndpoint? = runCatching {
        LanEndpoint.parse(URLDecoder.decode(value, "UTF-8"))
    }.getOrNull()

    /** The members of a flat JSON object as they are written, or null when it is not one. */
    internal fun flatJson(text: String): Map<String, String>? {
        if (!text.endsWith('}')) return null
        val body = text.substring(1, text.lastIndex)
        val fields = mutableMapOf<String, String>()
        var offset = 0
        while (offset < body.length) {
            val name = fieldName.matchAt(body, offset) ?: return null
            if (fields.size >= 24) return null
            offset = name.range.last + 1
            val value = if (body.getOrNull(offset) == '"') {
                val end = textEnd(body, offset)
                if (end < 0) return null
                body.substring(offset + 1, end).also { offset = end + 1 }
            } else (plainValue.matchAt(body, offset) ?: return null).also { offset = it.range.last + 1 }.value
            if (fields.put(name.groupValues[1], value) != null) return null
            while (offset < body.length && body[offset] in SPACES) offset++
            if (offset == body.length) break
            if (body[offset++] != ',' || offset == body.length) return null
        }
        return fields
    }

    private fun legacyJson(text: String): RoomInvite? {
        val fields = flatJson(text) ?: return null
        if (fields["v"] !in setOf("1", "2") || fields["t"].isNullOrBlank() ||
            fields["t"]?.lowercase() in setOf("null", "bt", "ble", "bluetooth", "relay")) return null
        val host = fields["ip"] ?: return null
        val port = fields["port"]?.toIntOrNull() ?: return null
        val target = LanEndpoint.from(host, port) ?: return null
        val code = fields["rc"].orEmpty().takeUnless { it == "null" }.orEmpty()
        val token = fields["tk"].orEmpty().takeUnless { it == "null" }.orEmpty()
        if (code.isNotEmpty() && !legacy.matches(code) || token.isNotEmpty() && !oldToken.matches(token)) return null
        return RoomInvite(code, NearbyTransport.LAN, endpoint = target)
    }

    fun invitation(value: String): RoomInvite? {
        if (value.length > 512) return null
        val text = value.trim()
        if (legacy.matches(text)) return RoomInvite(text)
        if (text.startsWith('{')) return legacyJson(text)
        if (!text.startsWith(PREFIX)) {
            val address = text.substringBefore('#')
            if (address != text && !oldToken.matches(text.substringAfter('#'))) return null
            return LanEndpoint.parse(address)?.let { RoomInvite("", NearbyTransport.LAN, endpoint = it) }
        }
        val payload = text.removePrefix(PREFIX)
        if (legacy.matches(payload)) return RoomInvite(payload)
        direct.matchEntire(payload)?.groupValues?.let { parts ->
            val target = endpoint(parts[1]) ?: return null
            return RoomInvite(parts[2], NearbyTransport.LAN, endpoint = target)
        }
        val path = payload.substringBefore('?')
        val parts = scoped.matchEntire(path)?.groupValues ?: return null
        val transport = when (parts[2]) {
            "lan" -> NearbyTransport.LAN
            "net" -> NearbyTransport.INTERNET
            else -> NearbyTransport.BLE
        }
        if (path == payload) return RoomInvite(parts[1], transport, parts[3])
        if (transport != NearbyTransport.LAN) return null
        val query = encodedEndpoint.matchEntire(payload.substringAfter('?')) ?: return null
        val target = endpoint(query.groupValues[1]) ?: return null
        return RoomInvite(parts[1], transport, parts[3], target)
    }

    fun sharedInvitation(value: String): RoomInvite? {
        if (value.length > 512) return null
        invitation(value)?.let { return it }
        val link = value.lineSequence().map(String::trim).filter { it.startsWith(PREFIX) }.singleOrNull() ?: return null
        return invitation(link)
    }

    fun codeIn(value: String): String? = invitation(value)?.code
}
