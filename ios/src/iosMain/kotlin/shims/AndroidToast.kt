@file:Suppress("PackageDirectoryMismatch")
package android.widget

import android.content.Context
import com.kc.board.mainWindow
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.*
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_SEC
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/**
 * A short notice over the whole app, open sheets and dialogs included: those cover whatever the app itself draws, so
 * this is a view of the window's own, added last and out of the way of touches.
 */
class Toast private constructor(private val text: String) {
    fun show() {
        val window = mainWindow ?: return
        shown?.removeFromSuperview()
        val (width, height) = window.bounds.useContents { size.width to size.height }
        val label = UILabel().apply {
            text = this@Toast.text
            textColor = UIColor.whiteColor
            font = UIFont.systemFontOfSize(14.0)
            numberOfLines = 0
            textAlignment = NSTextAlignmentCenter
        }
        val (w, h) = label.sizeThatFits(CGSizeMake(minOf(width - 84, 480.0), 400.0)).useContents { this.width to this.height }
        label.setFrame(CGRectMake(18.0, 10.0, w, h))
        val bottom = window.safeAreaInsets.useContents { bottom }
        val notice = UIView(CGRectMake((width - w - 36) / 2, height - bottom - 24 - h - 20, w + 36, h + 20)).apply {
            backgroundColor = UIColor(white = .125, alpha = .9)
            layer.cornerRadius = minOf(20.0, (h + 20) / 2)
            userInteractionEnabled = false
            autoresizingMask = UIViewAutoresizingFlexibleTopMargin or UIViewAutoresizingFlexibleLeftMargin or UIViewAutoresizingFlexibleRightMargin
            addSubview(label)
        }
        shown = notice
        window.addSubview(notice)
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, text)
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 5 * NSEC_PER_SEC.toLong() / 2), dispatch_get_main_queue()) {
            notice.removeFromSuperview()
            if (shown === notice) shown = null
        }
    }

    companion object {
        const val LENGTH_SHORT = 0
        private var shown: UIView? = null
        fun makeText(@Suppress("UNUSED_PARAMETER") context: Context, text: String, @Suppress("UNUSED_PARAMETER") length: Int) = Toast(text)
    }
}
