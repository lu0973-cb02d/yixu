@file:Suppress("PackageDirectoryMismatch")
package android.view

import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle

object HapticFeedbackConstants { const val KEYBOARD_TAP = 3 }

object View {
    private val tap by lazy { UIImpactFeedbackGenerator(UIImpactFeedbackStyle.UIImpactFeedbackStyleLight) }
    fun performHapticFeedback(@Suppress("UNUSED_PARAMETER") kind: Int) = tap.impactOccurred()
}
