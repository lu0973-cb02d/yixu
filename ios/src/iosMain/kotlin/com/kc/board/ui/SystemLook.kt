package com.kc.board.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.kc.board.net.NearbyTransport
import com.kc.board.net.PartyController
import com.kc.board.net.PartyPhase
import com.kc.board.net.PartyState
import com.kc.board.net.RoomController
import com.kc.board.net.RoomPhase
import com.kc.board.net.RoomState
import kotlinx.coroutines.delay
import platform.Foundation.NSLog
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityReduceMotionStatusDidChangeNotification
import platform.UIKit.UIApplication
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

/**
 * Whether the screen stays on by itself. An iPhone that locks stops the app within seconds, and a Wi-Fi room it carries ends
 * for everyone; so it does not lock while this phone is at a table or ledger with others and something still happens there.
 */
internal class ScreenWatch {
    private var room: RoomState? = null
    private var party: PartyState? = null
    private var since = 0L

    /** [keeps]: this phone carries a room for others that its player has left; that ends by itself when they have gone. */
    fun staysOn(room: RoomState?, party: PartyState?, keeps: Boolean, now: Long): Boolean {
        if (room !== this.room || party !== this.party) { this.room = room; this.party = party; since = now }
        if (keeps) return true
        val together = room?.phase in AT_A_TABLE || party?.phase in AT_A_LEDGER
        val carries = room?.isHost == true && room.transport != NearbyTransport.INTERNET || party?.hosting == true
        return together && now - since < if (carries) CARRYING_MS else QUIET_MS
    }

    companion object {
        /** How long nothing has to happen before the phone may lock; longer for the phone the others depend on. */
        const val QUIET_MS = 10 * 60_000L
        const val CARRYING_MS = 30 * 60_000L
        private val AT_A_TABLE = setOf(RoomPhase.JOINING, RoomPhase.LOBBY, RoomPhase.PLAYING)
        private val AT_A_LEDGER = setOf(PartyPhase.CONNECTING, PartyPhase.CONNECTED)
    }
}

@Composable
internal fun KeepsScreenOn() = LaunchedEffect(Unit) {
    val watch = ScreenWatch()
    while (true) {
        val rooms = RoomController.current
        val on = watch.staysOn(rooms?.state, PartyController.current?.state, rooms?.keepsRoom == true, SystemClock.elapsedRealtime())
        if (UIApplication.sharedApplication.idleTimerDisabled != on) {
            UIApplication.sharedApplication.idleTimerDisabled = on
            NSLog(if (on) "screen stays on" else "screen may lock")
        }
        delay(2000)
    }
}
