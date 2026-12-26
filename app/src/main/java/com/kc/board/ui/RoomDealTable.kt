package com.kc.board.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.kc.board.net.RoomController
import com.kc.board.net.RoomPhase
import com.kc.board.net.RoomState
import com.kc.board.net.mayAdjust
import com.kc.board.net.scoresLocked
import com.kc.board.net.topUp
import com.kc.board.shared.deal.blackjack.*
import com.kc.board.shared.deal.computerName
import com.kc.board.shared.deal.doudizhu.*
import com.kc.board.shared.deal.holdem.HoldemView
import com.kc.board.shared.deal.mahjong.MahjongView
import com.kc.board.shared.deal.zhajinhua.*
import com.kc.board.shared.score.standing

/** The deal table inside a nearby room. Only this member's view ever reaches this device. */
@Composable
internal fun RoomDealTable(state: RoomState, controller: RoomController, onBack: () -> Unit) {
    var rules by rememberSaveable { mutableStateOf(false) }
    var showScores by rememberSaveable { mutableStateOf(false) }
    if (rules) {
        androidx.activity.compose.BackHandler { rules = false }
        RulesPage(state.game) { rules = false }
        return
    }
    val encoded = state.deal ?: return
    val view = remember(encoded) { decodeView(state.game, encoded) } ?: return
    val names = (0 until state.seats).map { seat -> state.members.firstOrNull { it.seat == seat }?.name ?: computerName(seat) }
    val canAct = state.phase == RoomPhase.PLAYING && state.mySeat >= 0
    val scores = state.scores?.let {
        RoomScores(it, state.scoresLocked(), controller::adjustScore, controller::resetScores, "牌局进行中不能清零，请先结束牌局", state::mayAdjust,
            onReport = if (state.level > 0) controller::askReport else null)
    }
    val menu = buildList {
        if (state.isHost) add(MenuEntry("结束牌局（回到等候室）", onClick = controller::backToLobby))
    }
    val mode = if (state.mySeat < 0) "观战"
        else if (state.transport == com.kc.board.net.NearbyTransport.INTERNET) "互联网联机" else "附近联机"
    val brokeHint = if (state.isHost) "补充后从下一手开始参加" else "请房主在计分器里补充筹码"
    // One tap for the host, as at a local table; it is spent until the table shows something new.
    var refilled by remember(encoded) { mutableStateOf(false) }
    fun topUp(target: Int): (() -> Unit)? = if (refilled) null
        else state.topUp(target) { seat, delta, note -> refilled = true; controller.adjustScore(seat, delta, note) }
    val onScores = scores?.let { { showScores = true } }
    val toppedUp = remember(state.scores) { state.scores?.toppedUpSeats().orEmpty() }
    val standing = remember(state.scores, state.mySeat) { state.scores?.standing(state.game, state.mySeat.takeIf { it >= 0 }) }
    CompositionLocalProvider(LocalStanding provides standing) { when (view) {
        is BlackjackView -> BlackjackTableView(
            view, names, state.computers, mode, canAct = canAct, message = state.message,
            onMove = { controller.act(it.encode()) },
            onBack = onBack, onRules = { rules = true }, onScores = onScores, brokeHint = brokeHint,
            onTopUp = topUp(view.rules.initialBalance), menu = menu, toppedUp = toppedUp, showReady = true,
        )
        is ZhajinhuaView -> ZhajinhuaTableView(
            view, names, state.computers, mode, canAct = canAct, message = state.message,
            onMove = { controller.act(it.encode()) },
            onBack = onBack, onRules = { rules = true }, onScores = onScores, brokeHint = brokeHint,
            onTopUp = topUp(view.rules.initialBalance), menu = menu, toppedUp = toppedUp, showReady = true,
        )
        is DoudizhuView -> DoudizhuTableView(
            view, names, state.computers, mode, canAct = canAct, message = state.message,
            onMove = { controller.act(it.encode()) },
            onBack = onBack, onRules = { rules = true }, onScores = onScores, menu = menu, showReady = true,
        )
        is HoldemView -> HoldemTableView(
            view, names, state.computers, mode, canAct = canAct, message = state.message,
            onMove = { controller.act(it.encode()) },
            onBack = onBack, onRules = { rules = true }, onScores = onScores, brokeHint = brokeHint,
            onTopUp = topUp(view.topUpTo), menu = menu, toppedUp = toppedUp, showReady = true,
        )
        is MahjongView -> MahjongTableView(
            view, names, state.computers, mode, canAct = canAct, message = state.message,
            onMove = { controller.act(it.encode()) },
            onBack = onBack, onRules = { rules = true }, onScores = onScores, menu = menu, showReady = true,
        )
    } }
    if (showScores && scores != null) scores.Dialog(state.game) { showScores = false }
}
