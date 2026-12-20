package com.kc.board

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ComposeUIViewController
import com.kc.board.ui.KBoardApp
import com.kc.board.ui.RoomInviteInbox
import kotlinx.cinterop.ObjCObjectBase.OverrideInit
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toCValues
import kotlinx.coroutines.delay
import platform.Foundation.NSStringFromClass
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDelegateProtocol
import platform.UIKit.UIApplicationDelegateProtocolMeta
import platform.UIKit.UIApplicationMain
import platform.UIKit.UIOpenURLContext
import platform.UIKit.UIResponder
import platform.UIKit.UIResponderMeta
import platform.UIKit.UIScene
import platform.UIKit.UISceneConfiguration
import platform.UIKit.UISceneConnectionOptions
import platform.UIKit.UISceneSession
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.UIWindowSceneDelegateProtocol
import platform.UIKit.UIWindowSceneDelegateProtocolMeta

internal var mainWindow: UIWindow? = null

fun main(args: Array<String>) {
    memScoped {
        val argv = (arrayOf("yixu") + args).map { it.cstr.ptr }.toCValues()
        autoreleasepool { UIApplicationMain(args.size + 1, argv, null, NSStringFromClass(AppDelegate)) }
    }
}

class AppDelegate @OverrideInit constructor() : UIResponder(), UIApplicationDelegateProtocol {
    companion object : UIResponderMeta(), UIApplicationDelegateProtocolMeta

    override fun application(application: UIApplication, didFinishLaunchingWithOptions: Map<Any?, *>?): Boolean = true

    override fun application(
        application: UIApplication, configurationForConnectingSceneSession: UISceneSession, options: UISceneConnectionOptions,
    ): UISceneConfiguration = UISceneConfiguration("main", configurationForConnectingSceneSession.role).apply {
        setDelegateClass(SceneDelegate)
    }
}

class SceneDelegate @OverrideInit constructor() : UIResponder(), UIWindowSceneDelegateProtocol {
    companion object : UIResponderMeta(), UIWindowSceneDelegateProtocolMeta

    private var shown: UIWindow? = null
    override fun window(): UIWindow? = shown
    override fun setWindow(window: UIWindow?) { shown = window }

    override fun scene(scene: UIScene, willConnectToSession: UISceneSession, options: UISceneConnectionOptions) {
        val window = UIWindow(windowScene = scene as? UIWindowScene ?: return)
        shown = window
        mainWindow = window
        window.rootViewController = ComposeUIViewController { Root() }
        window.makeKeyAndVisible()
        opened(options.URLContexts)
    }

    @ObjCSignatureOverride
    override fun scene(scene: UIScene, openURLContexts: Set<*>) { opened(openURLContexts) }

    /** The system hands over nothing at all, not an empty set, when the app was not opened by a link. */
    private fun opened(links: Set<*>?) =
        links?.forEach { link -> RoomInviteInbox.receive((link as? UIOpenURLContext)?.URL?.absoluteString) }
}

@Composable
private fun Root() {
    Box(Modifier.fillMaxSize()) {
        KBoardApp()
        Toast.shown?.let { text ->
            LaunchedEffect(Toast.serial) { delay(2500); Toast.shown = null }
            Text(
                text,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp)
                    .background(Color(0xE6202020), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
                color = Color.White, fontSize = 14.sp,
            )
        }
    }
}
