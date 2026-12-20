package com.kc.board.net

import kotlinx.coroutines.IO as BackgroundThreads
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.NSProcessInfo

// JVM names the shared room code uses without an import.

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

/** The iPhone asks for permissions itself and reports a refusal as a failed connection, so nothing here throws this. */
internal class SecurityException : RuntimeException()

/** Only named and marked when a pool is set up; the system runs the work on its own threads. */
internal class Thread(@Suppress("UNUSED_PARAMETER") job: android.os.Runnable, @Suppress("UNUSED_PARAMETER") name: String) { var isDaemon = false }
