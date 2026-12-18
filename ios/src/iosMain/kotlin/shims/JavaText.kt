@file:Suppress("PackageDirectoryMismatch")
package java.text

import java.util.Date
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.dateWithTimeIntervalSince1970

class SimpleDateFormat(pattern: String, locale: String) {
    private val format = NSDateFormatter().apply { dateFormat = pattern; this.locale = NSLocale(localeIdentifier = locale) }
    fun format(date: Date): String = format.stringFromDate(NSDate.dateWithTimeIntervalSince1970(date.time / 1000.0))
}
