@file:Suppress("PackageDirectoryMismatch")
package java.util.concurrent

import android.os.Runnable
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue

enum class TimeUnit(internal val millis: Long) { MILLISECONDS(1), SECONDS(1000) }

/** The system's own background threads; the count and the thread settings asked for are left to it. */
object Executors {
    fun <T> newFixedThreadPool(@Suppress("UNUSED_PARAMETER") size: Int, @Suppress("UNUSED_PARAMETER") factory: (Runnable) -> T) = Background
    object Background {
        fun execute(work: () -> Unit) = dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) { work() }
    }
}
