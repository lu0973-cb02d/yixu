package com.kc.board.net

import java.security.SecureRandom
import kotlin.random.Random
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.posix.AF_INET6
import platform.darwin.inet_pton

/** Frames are only counted on the main thread here (both iPhone transports deliver there), so nothing needs a lock. */
@Target(AnnotationTarget.FUNCTION)
internal annotation class Synchronized

/** Unpredictable numbers for room codes, shuffles and dice. */
internal fun secureRandom(): Random = SecureRandom()

/** The sixteen bytes of a written-out IPv6 address; null for anything else, an IPv4 address in IPv6 form included. */
internal fun numericIp6(text: String): ByteArray? {
    if ('%' in text) return null
    val bytes = ByteArray(16)
    val read = bytes.usePinned { inet_pton(AF_INET6, text, it.addressOf(0)) }
    val mapped = (0 until 10).all { bytes[it] == 0.toByte() } && bytes[10] == (-1).toByte() && bytes[11] == (-1).toByte()
    return bytes.takeIf { read == 1 && !mapped }
}
