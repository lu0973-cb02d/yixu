package com.kc.board.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityReduceMotionStatusDidChangeNotification
import platform.UIKit.UIUserInterfaceStyle

/** Follows 设置 → 辅助功能 → 动态效果 → 减弱动态效果. */
@Composable
internal fun rememberSystemMotion(): State<Boolean> {
    val allowed = remember { mutableStateOf(!UIAccessibilityIsReduceMotionEnabled()) }
    DisposableEffect(Unit) {
        val centre = NSNotificationCenter.defaultCenter
        val watcher = centre.addObserverForName(UIAccessibilityReduceMotionStatusDidChangeNotification, null, NSOperationQueue.mainQueue) {
            allowed.value = !UIAccessibilityIsReduceMotionEnabled()
        }
        onDispose { centre.removeObserver(watcher) }
    }
    return allowed
}

/** A dark window gets light status bar text, a light one dark text; the keyboard follows too. */
@Composable
internal fun SystemBars(theme: BoardTheme) = SideEffect {
    com.kc.board.mainWindow?.overrideUserInterfaceStyle =
        if (theme.dark) UIUserInterfaceStyle.UIUserInterfaceStyleDark else UIUserInterfaceStyle.UIUserInterfaceStyleLight
}
