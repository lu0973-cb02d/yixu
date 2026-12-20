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

class UUID private constructor(private val text: String) {
    override fun toString() = text
    companion object {
        fun randomUUID() = UUID(platform.Foundation.NSUUID().UUIDString.lowercase())
        fun fromString(text: String): UUID {
            require(Regex("[0-9a-fA-F]{1,8}-[0-9a-fA-F]{1,4}-[0-9a-fA-F]{1,4}-[0-9a-fA-F]{1,4}-[0-9a-fA-F]{1,12}").matches(text)) { "not a UUID" }
            return UUID(text.lowercase())
        }
    }
}
