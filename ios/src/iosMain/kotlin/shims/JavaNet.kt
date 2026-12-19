@file:Suppress("PackageDirectoryMismatch")
package java.net

import java.io.IOException
import java.io.InterruptedIOException
import platform.Foundation.NSURL

class UnknownHostException(message: String? = null) : IOException(message)
class ConnectException(message: String? = null) : IOException(message)
class SocketTimeoutException(message: String? = null) : InterruptedIOException(message)

class URI(text: String) { val host: String? = NSURL.URLWithString(text)?.host }

object URLEncoder {
    /** Form encoding, as Java does it. */
    fun encode(text: String, @Suppress("UNUSED_PARAMETER") charset: String): String = buildString {
        for (b in text.encodeToByteArray()) {
            val c = (b.toInt() and 255).toChar()
            when {
                c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-_.*" -> append(c)
                c == ' ' -> append('+')
                else -> append('%').append((b.toInt() and 255).toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}

object URLDecoder {
    fun decode(text: String, @Suppress("UNUSED_PARAMETER") charset: String): String {
        val out = ArrayList<Byte>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '+' -> { out += ' '.code.toByte(); i++ }
                c == '%' -> {
                    require(i + 3 <= text.length) { "incomplete escape" }
                    out += text.substring(i + 1, i + 3).toInt(16).toByte(); i += 3
                }
                else -> { c.toString().encodeToByteArray().forEach { out += it }; i++ }
            }
        }
        return out.toByteArray().decodeToString()
    }
}
