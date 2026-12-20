@file:Suppress("PackageDirectoryMismatch")
package java.security

import kotlin.random.Random
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

/** The system's unpredictable numbers. */
class SecureRandom : Random() {
    override fun nextBits(bitCount: Int): Int {
        if (bitCount == 0) return 0
        val b = nextBytes(ByteArray(4))
        return ((b[0].toInt() and 255 shl 24) or (b[1].toInt() and 255 shl 16) or (b[2].toInt() and 255 shl 8) or (b[3].toInt() and 255)) ushr (32 - bitCount)
    }
    override fun nextBytes(array: ByteArray): ByteArray {
        if (array.isNotEmpty()) array.usePinned {
            check(SecRandomCopyBytes(kSecRandomDefault, array.size.toULong(), it.addressOf(0)) == 0) { "no secure random numbers" }
        }
        return array
    }
}
