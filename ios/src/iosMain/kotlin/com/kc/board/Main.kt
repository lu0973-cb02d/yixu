package com.kc.board

import androidx.compose.ui.window.ComposeUIViewController
import com.kc.board.ui.KBoardApp
import com.kc.board.ui.KeepsScreenOn
import com.kc.board.ui.RoomInviteInbox
import kotlinx.cinterop.ObjCObjectBase.OverrideInit
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toCValues
import kotlin.native.setUnhandledExceptionHook
import kotlin.native.terminateWithUnhandledException
import platform.Foundation.NSLog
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

/** A line for the system's log. It is the format itself: a Kotlin text among the values after it arrives as something else than %@ expects. */
internal fun tell(line: String) = NSLog(line.replace("%", "%%"))

/** Says in the system's log what went wrong before the app ends: the system's own crash report names only the place. */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
private fun tellFaults() {
    setUnhandledExceptionHook { fault ->
        // Line by line, since the log cuts a long message short.
        fault.stackTraceToString().lineSequence().take(60).forEach { tell("YIXU FAULT " + it.take(400)) }
        terminateWithUnhandledException(fault)
    }
}

@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
fun main(args: Array<String>) {
    tellFaults()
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
        window.rootViewController = ComposeUIViewController { KeepsScreenOn(); KBoardApp() }
        window.makeKeyAndVisible()
        opened(options.URLContexts)
    }

    @ObjCSignatureOverride
    override fun scene(scene: UIScene, openURLContexts: Set<*>) { opened(openURLContexts) }

    /** The system hands over nothing at all, not an empty set, when the app was not opened by a link. */
    private fun opened(links: Set<*>?) =
        links?.forEach { link -> RoomInviteInbox.receive((link as? UIOpenURLContext)?.URL?.absoluteString) }
}
