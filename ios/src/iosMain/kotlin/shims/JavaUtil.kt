@file:Suppress("PackageDirectoryMismatch")
package java.util

import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSDate

class Calendar private constructor() {
    fun get(@Suppress("UNUSED_PARAMETER") field: Int): Int = NSCalendar.currentCalendar.component(NSCalendarUnitHour, NSDate()).toInt()
    companion object {
        const val HOUR_OF_DAY = 11
        fun getInstance() = Calendar()
    }
}

class Date(val time: Long)

object Locale { const val CHINA = "zh_CN" }
