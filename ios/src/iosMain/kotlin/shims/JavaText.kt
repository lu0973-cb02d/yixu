@file:Suppress("PackageDirectoryMismatch")
package java.text

import java.util.Date
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.dateWithTimeIntervalSince1970

/**
 * Only digits are written this way, so the locale asked for plays no part: with a real one, a phone set to the 12-hour clock
 * writes 下午3:05 for HH:mm.
 */
class SimpleDateFormat(pattern: String, @Suppress("UNUSED_PARAMETER") locale: String) {
    private val format = NSDateFormatter().apply { this.locale = NSLocale(localeIdentifier = "en_US_POSIX"); dateFormat = pattern }
    fun format(date: Date): String = format.stringFromDate(NSDate.dateWithTimeIntervalSince1970(date.time / 1000.0))
}
