package com.kc.board.online

import kotlinx.coroutines.IO as BackgroundThreads
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.NSProcessInfo

// JVM names the shared account code uses without an import.

internal typealias Volatile = kotlin.concurrent.Volatile

internal object System {
    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()
    /** Only ever goes up. */
    fun nanoTime(): Long = (NSProcessInfo.processInfo.systemUptime * 1e9).toLong()
}

private val monitor = NSRecursiveLock()

/** One lock for everything: these sections are short and rarely contended. */
internal inline fun <T> synchronized(@Suppress("UNUSED_PARAMETER") owner: Any, block: () -> T): T {
    monitor.lock()
    try { return block() } finally { monitor.unlock() }
}

internal val kotlinx.coroutines.Dispatchers.IO: kotlinx.coroutines.CoroutineDispatcher get() = kotlinx.coroutines.Dispatchers.BackgroundThreads

internal fun String.codePointCount(from: Int, until: Int): Int = (from until until).count { !(this[it].isLowSurrogate() && it > from && this[it - 1].isHighSurrogate()) }
