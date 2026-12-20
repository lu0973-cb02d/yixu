package com.kc.board.net

import java.net.Inet6Address
import java.net.InetAddress
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/** Unpredictable numbers for room codes, shuffles and dice. */
internal fun secureRandom(): Random = SecureRandom().asKotlinRandom()

/** The sixteen bytes of a written-out IPv6 address; null for anything else, an IPv4 address in IPv6 form included. */
internal fun numericIp6(text: String): ByteArray? =
    (runCatching { InetAddress.getByName(text) }.getOrNull() as? Inet6Address)?.address
