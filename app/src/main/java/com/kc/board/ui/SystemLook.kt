package com.kc.board.ui

import android.app.Activity
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.kc.board.shared.table.*

/** Whether the phone itself allows animations (developer options or accessibility can turn them off). */
@Composable
internal fun rememberSystemMotion(): State<Boolean> {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scaleSetting = Settings.Global.ANIMATOR_DURATION_SCALE
    fun animationsEnabled() = Settings.Global.getFloat(resolver, scaleSetting, 1f) > 0f
    return produceState(initialValue = animationsEnabled(), key1 = resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { value = animationsEnabled() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(scaleSetting), false, observer)
        value = animationsEnabled()
        awaitDispose { resolver.unregisterContentObserver(observer) }
    }
}

/** Colours the status and navigation bars to suit [theme]. */
@Composable
internal fun SystemBars(theme: BoardTheme) {
    val context = LocalContext.current
    val view = LocalView.current
    SideEffect {
        val window = (context as? Activity)?.window
        if (window != null && Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            window.statusBarColor = theme.colors.background.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor =
                if (Build.VERSION.SDK_INT >= 26) theme.colors.background.toArgb()
                else BoardTheme.INK.colors.background.toArgb()
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val mask =
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window?.insetsController?.setSystemBarsAppearance(if (theme.dark) 0 else mask, mask)
        } else {
            @Suppress("DEPRECATION")
            val light =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                    if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
            @Suppress("DEPRECATION")
            view.systemUiVisibility =
                if (theme.dark) view.systemUiVisibility and light.inv()
                else view.systemUiVisibility or light
        }
    }
}
