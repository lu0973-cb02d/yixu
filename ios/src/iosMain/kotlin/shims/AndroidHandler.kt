@file:Suppress("PackageDirectoryMismatch")
package android.os

import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

fun interface Runnable { fun run() }

object Looper { fun getMainLooper(): Looper = this }

/** Work on the main thread, in order. Only the main looper exists here. */
class Handler(@Suppress("UNUSED_PARAMETER") looper: Looper) {
    /** Bumped when a [Runnable] is taken back, so what was already queued for it does nothing. */
    private val rounds = mutableMapOf<Runnable, Int>()

    fun post(block: Runnable): Boolean { dispatch_async(dispatch_get_main_queue()) { block.run() }; return true }

    /** Called on the main thread only, as is [removeCallbacks]. */
    fun postDelayed(block: Runnable, millis: Long): Boolean {
        val round = rounds[block]
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, millis * 1_000_000), dispatch_get_main_queue()) {
            if (rounds[block] == round) block.run()
        }
        return true
    }

    fun removeCallbacks(block: Runnable) { rounds[block] = (rounds[block] ?: 0) + 1 }
}
