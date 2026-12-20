@file:Suppress("PackageDirectoryMismatch")
package android.os

import platform.Foundation.NSProcessInfo

object SystemClock {
    /** Milliseconds that only ever go up. */
    fun uptimeMillis(): Long = (NSProcessInfo.processInfo.systemUptime * 1000).toLong()
    fun elapsedRealtime(): Long = uptimeMillis()
}
