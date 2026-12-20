package com.kc.board

import kotlin.native.Platform
import platform.Foundation.NSBundle

/** The build's own settings; a default server is written into Info.plist when the app is packed (ios/README.md). */
internal object BuildConfig {
    val DEBUG: Boolean = Platform.isDebugBinary
    val DEFAULT_SERVER: String = text("YixuServer")
    val DEFAULT_SERVER_PIN: String = text("YixuServerPin")
    val VERSION_NAME: String = text("CFBundleShortVersionString")
    private fun text(key: String) = NSBundle.mainBundle.objectForInfoDictionaryKey(key) as? String ?: ""
}
