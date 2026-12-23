package com.kc.board.ui

import android.content.Context
import android.graphics.Paint
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PlatformImeOptions
import androidx.compose.ui.text.platform.SystemFont
import kotlinx.cinterop.useContents
import kotlinx.coroutines.IO as BackgroundThreads
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.TextLine
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSDate
import platform.Foundation.NSURL
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIDevice
import platform.UIKit.UIKeyboardTypeNumbersAndPunctuation
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

// The iPhone's version of the Android app's Platform.kt, plus the few JVM names the shared screens use.

/** iPhone keyboards have no hide key that arrives as Back. */
internal fun Modifier.dropsKeyboardOnItsHideKey(@Suppress("UNUSED_PARAMETER") watch: SheetCloseWatch): Modifier = this

/**
 * Whether this system answers a wish for bold Chinese letters with thin ones. From iOS 26 on it does; Compose then thickens
 * them itself, and some, 炸 or 建, come out as mere outlines (see FontTest).
 */
internal val thinChinese: Boolean by lazy {
    val bold = FontMgr.default.matchFamilyStyleCharacter(null, FontStyle(600, FontWidth.NORMAL, FontSlant.UPRIGHT), arrayOf("zh-Hans"), '建'.code)
    bold != null && bold.fontStyle.weight < 600
}

/** The lettering of the whole app: Apple's own, but on such a system PingFang, asked for by name, for all that is bold. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal val appFont: FontFamily by lazy {
    if (!thinChinese) FontFamily.Default else FontFamily(
        listOf(SystemFont(".AppleSystemUIFont", FontWeight.Normal)) + listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { SystemFont("PingFang SC", it) },
    )
}
internal val appSerif: FontFamily by lazy { if (thinChinese) appFont else FontFamily.Serif }

/** Digits and a minus sign, which the iPhone's plain number keys lack. */
internal val signedNumberKeys = KeyboardOptions(
    keyboardType = KeyboardType.Number,
    platformImeOptions = PlatformImeOptions { keyboardType(UIKeyboardTypeNumbersAndPunctuation) },
)

internal object System {
    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()
}

internal val kotlinx.coroutines.Dispatchers.IO: kotlinx.coroutines.CoroutineDispatcher get() = kotlinx.coroutines.Dispatchers.BackgroundThreads

/** Puts [content] on the clipboard. */
internal fun copyText(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") label: String, content: String): Boolean {
    UIPasteboard.generalPasteboard.string = content
    return true
}

/** The text on the clipboard, or null when it holds none; the iPhone asks the player first. */
internal fun clipboardText(@Suppress("UNUSED_PARAMETER") context: Context): String? = UIPasteboard.generalPasteboard.string

/** Opens the system's share sheet. */
internal fun shareText(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") title: String, text: String): Boolean {
    val top = topController() ?: return false
    val sheet = UIActivityViewController(listOf(text), null)
    // An iPad shows it as a bubble that needs a place to point at.
    sheet.popoverPresentationController?.apply {
        sourceView = top.view
        sourceRect = top.view.bounds.useContents { CGRectMake(size.width / 2, size.height / 2, 1.0, 1.0) }
    }
    top.presentViewController(sheet, true, null)
    return true
}

/** The screen on top, where system pages are opened from. */
internal fun topController(): UIViewController? {
    var top = com.kc.board.mainWindow?.rootViewController ?: return null
    while (true) top = top.presentedViewController ?: return top
}

/** This app's page in the phone's settings. */
internal fun openAppSettings() {
    NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let { UIApplication.sharedApplication.openURL(it, emptyMap<Any?, Any>(), null) }
}

/** App version and system, for the connection details a player can copy. */
internal fun appAndSystem(@Suppress("UNUSED_PARAMETER") context: Context): String =
    "弈叙 ${com.kc.board.BuildConfig.VERSION_NAME} · iOS ${UIDevice.currentDevice.systemVersion}"

internal object Math {
    const val PI = kotlin.math.PI
    fun toDegrees(radians: Double) = radians * 180 / PI
    fun toRadians(degrees: Double) = degrees * PI / 180
}

/** Android's Canvas.drawText: [y] is the baseline, [x] depends on the paint's alignment. */
internal fun Canvas.drawText(text: String, x: Float, y: Float, paint: Paint) {
    val line = TextLine.make(text, paint.font(text))
    val left = when (paint.textAlign) {
        Paint.Align.LEFT -> x
        Paint.Align.CENTER -> x - line.width / 2
        Paint.Align.RIGHT -> x - line.width
    }
    drawTextLine(line, left, y, org.jetbrains.skia.Paint().apply { color = paint.color; isAntiAlias = true })
}
