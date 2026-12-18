@file:Suppress("PackageDirectoryMismatch")
package androidx.compose.ui.platform

import android.content.Context
import android.content.res.Configuration
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalContext = staticCompositionLocalOf { Context() }
val LocalView = staticCompositionLocalOf { View }

/** The window in dp, as Android's configuration reports it. */
class WindowConfiguration(val screenWidthDp: Int, val screenHeightDp: Int) {
    val orientation get() = if (screenWidthDp > screenHeightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
}

object LocalConfiguration {
    val current: WindowConfiguration
        @Composable get() {
            val size = LocalWindowInfo.current.containerSize
            val density = LocalDensity.current.density
            return WindowConfiguration((size.width / density).toInt(), (size.height / density).toInt())
        }
}
