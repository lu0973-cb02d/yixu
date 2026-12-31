package com.kc.board.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.kc.board.shared.games.ludo.LudoMode
import com.kc.board.shared.score.standing
import com.kc.board.shared.table.*
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class Page {
    HOME,
    TABLE,
    ROOMS,
    PARTY,
    GUIDE,
    SETTINGS,
}

internal fun studioPrefs(context: Context): SharedPreferences =
    context.getSharedPreferences("kboard.settings", Context.MODE_PRIVATE)

internal data class PlaySetup(
    val ai: Boolean = false,
    val seat: Int = 0,
    val difficulty: Int = 1,
    val players: Int = 4,
    /** Who plays the computer side: the built-in computer or an AI model (xiangqi only). */
    val brain: com.kc.board.online.AiBrain = com.kc.board.online.AiBrain.BUILT_IN,
    /** 飞行棋 only. */
    val mode: LudoMode = LudoMode.STANDARD,
)

private fun SharedPreferences.setup(game: TableGame): PlaySetup {
    val count = if (game == TableGame.LUDO) getInt("players.${game.name}", 4).coerceIn(2, 4) else 2
    return PlaySetup(
        ai = getBoolean("ai.${game.name}", false),
        seat = getInt("seat.${game.name}", 0).coerceIn(0, count - 1),
        difficulty = getInt("difficulty.${game.name}", getInt("aiDefault", 1)).coerceIn(0, 2),
        players = count,
        brain = brain(game),
        mode = LudoMode.of(getString("mode.${game.name}", "").orEmpty()) ?: LudoMode.STANDARD,
    )
}

private fun gameKey(g: TableGame) = if (g.isDeal) dealKey(g) else "table.1.${g.name}"

private fun SharedPreferences.begin(g: TableGame, s: PlaySetup) {
    // After a finished game of 飞行棋 the next seat throws first, as in a room.
    val last = if (g == TableGame.LUDO) loadTable(g)?.takeIf { it.finished && it.playerCount == s.players } else null
    val session = if (g != TableGame.LUDO) TableSession(g)
        else TableSession(g, s.players, mode = s.mode, first = last?.let { (it.first + 1) % s.players } ?: 0)
    edit()
        .putString(gameKey(g), session.encode())
        .putBoolean("ai.${g.name}", s.ai)
        .putInt("seat.${g.name}", s.seat)
        .putInt("difficulty.${g.name}", s.difficulty)
        .putInt("players.${g.name}", s.players)
        .putString("mode.${g.name}", s.mode.code)
        .putString("brain.${g.name}", s.brain.id)
        .putString("brainName.${g.name}", s.brain.name)
        .putInt("revision.${g.name}", 0)
        .putBoolean("finished.${g.name}", false)
        .putBoolean("scored.${g.name}", false)
        .apply()
}

private fun SharedPreferences.loadTable(g: TableGame): TableSession? =
    getString(gameKey(g), null)?.let { TableSession.decode(it) }?.takeIf { it.game == g }

@Composable
fun KBoardApp() {
    val context = LocalContext.current
    val prefs = remember { studioPrefs(context) }
    // The signed-in account follows this phone's portrait (preset or photo), quietly and best effort.
    val account by remember(context) { com.kc.board.online.AccountStore.userFlow(context) }.collectAsState()
    val face = savedString("avatar", "p0")
    LaunchedEffect(face, account?.id) {
        if (account == null) return@LaunchedEffect
        delay(1500)
        try { com.kc.board.online.AccountApi.syncFace(context) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) {} // offline or refused: the next change or sign-in tries again
    }
    // Connections die while the phone is locked or another app is in front; they are taken up again without being asked.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                com.kc.board.net.RoomController.current?.returned()
                com.kc.board.net.PartyController.current?.returned()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var themeName by remember { mutableStateOf(prefs.getString("theme", BoardTheme.INK.name)) }
    val theme = BoardTheme.fromStored(themeName)
    var motion by remember { mutableStateOf(prefs.getBoolean("motion", true)) }
    val systemMotion by rememberSystemMotion()
    SystemBars(theme)
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var kind by rememberSaveable { mutableStateOf(TableGame.GOMOKU) }
    var rulesFrom by rememberSaveable { mutableStateOf(Page.HOME) }
    var setupGame by rememberSaveable { mutableStateOf<TableGame?>(null) }
    var generation by rememberSaveable { mutableIntStateOf(0) }
    val activeTables = remember { mutableMapOf<TableGame, TableSession>() }
    val roomViewState = rememberSaveableStateHolder()
    val pendingInvite = RoomInviteInbox.pending
    LaunchedEffect(pendingInvite) {
        if (pendingInvite != null) {
            setupGame = null
            page = Page.ROOMS
        }
    }
    val back: () -> Unit = { page = if (page == Page.GUIDE) rulesFrom else Page.HOME }
    BackHandler(
        enabled = page != Page.HOME && page != Page.ROOMS && page != Page.PARTY && setupGame == null,
        onBack = back,
    )
    KBoardTheme(theme) {
        CompositionLocalProvider(LocalMotion provides (motion && systemMotion)) {
            StudioAudio(prefs) {
                Box(
                    Modifier.fillMaxSize().background(KBoardColors.background),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    PageBackdrop(Modifier.matchParentSize())
                    PageTransition(page, motion && systemMotion, onReturn = { page = it }) { shown ->
                        val width =
                            if (shown == Page.TABLE || shown == Page.ROOMS) 1000.dp else 640.dp
                        Box(Modifier.widthIn(max = width).fillMaxSize()) {
                            when (shown) {
                                Page.HOME -> {
                                    val previous =
                                        remember(shown, generation) {
                                            TableGame.entries
                                                .filter { prefs.contains(gameKey(it)) }
                                                .associateWith { g ->
                                                    if (g.isDeal) "继续牌局"
                                                    else if (
                                                        prefs.getBoolean(
                                                            "finished.${g.name}",
                                                            false,
                                                        )
                                                    )
                                                        "查看棋局"
                                                    else "继续对局"
                                                }
                                        }
                                    val last = remember(shown, generation) {
                                        TableGame.entries.firstOrNull { it.name == prefs.getString("lastGame", null) }
                                    }
                                    HomeScreen(
                                        previous,
                                        last,
                                        { g ->
                                            prefs.edit().putString("lastGame", g.name).apply()
                                            kind = g
                                            if (previous.containsKey(g)) page = Page.TABLE
                                            else setupGame = g
                                        },
                                        { page = Page.ROOMS },
                                        { page = Page.PARTY },
                                        { page = Page.SETTINGS },
                                    )
                                }
                                Page.ROOMS ->
                                    roomViewState.SaveableStateProvider("nearby") {
                                        RoomsScreen(onBack = back)
                                    }
                                Page.PARTY -> PartyScreen(onBack = back)
                                Page.TABLE ->
                                    if (kind.isDeal) key(kind, generation) {
                                        LocalDealTable(
                                            kind, prefs, back,
                                            { rulesFrom = Page.TABLE; page = Page.GUIDE },
                                            { setupGame = kind },
                                            {
                                                // Leave first so the table stops (its computer turn is keyed on the page), then drop the save.
                                                page = Page.HOME
                                                prefs.edit().remove(dealKey(kind)).apply()
                                            },
                                            paused = setupGame != null || page != Page.TABLE,
                                        )
                                    } else key(kind, generation) {
                                        val saved by
                                            produceState<TableSession?>(
                                                activeTables[kind],
                                                kind,
                                                generation,
                                            ) {
                                                if (value == null) {
                                                    val loaded =
                                                        withContext(Dispatchers.Default) {
                                                            prefs.loadTable(kind)
                                                                ?: TableSession(kind)
                                                        }
                                                    activeTables[kind] = loaded
                                                    value = loaded
                                                }
                                            }
                                        saved?.let { table ->
                                            LocalTable(
                                                table,
                                                prefs.setup(kind),
                                                prefs,
                                                back,
                                                {
                                                    rulesFrom = Page.TABLE
                                                    page = Page.GUIDE
                                                },
                                                { setupGame = kind },
                                                {
                                                    page = Page.HOME
                                                    activeTables.remove(kind)
                                                    prefs.edit().remove(gameKey(kind)).remove("revision.${kind.name}").apply()
                                                },
                                                paused = setupGame != null || page != Page.TABLE,
                                            )
                                        }
                                            ?: Box(
                                                Modifier.fillMaxSize(),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                CircularProgressIndicator()
                                            }
                                    }
                                Page.GUIDE -> RulesPage(kind, back)
                                Page.SETTINGS ->
                                    SettingsPage(
                                        theme,
                                        motion,
                                        {
                                            themeName = it.name
                                            prefs.edit().putString("theme", it.name).apply()
                                        },
                                        {
                                            motion = it
                                            prefs.edit().putBoolean("motion", it).apply()
                                        },
                                        back,
                                    )
                            }
                        }
                    }
                }
                setupGame?.takeIf { it.isDeal }?.let { target ->
                    DealSetupDialog(
                        target, remember(target, generation) { prefs.dealSetup(target) }, prefs.contains(dealKey(target)),
                        { setupGame = null },
                        { chosen ->
                            prefs.beginDeal(target, chosen)
                            kind = target
                            generation++
                            setupGame = null
                            page = Page.TABLE
                        },
                    )
                }
                setupGame?.takeIf { !it.isDeal }?.let { target ->
                    val replaces =
                        prefs.getInt("revision.${target.name}", 0) > 0 &&
                            !prefs.getBoolean("finished.${target.name}", false)
                    val config = remember(target, generation) {
                        val last = prefs.setup(target)
                        // A game against the computer is over: the one who began it suggests that the other begins now.
                        val turnabout = last.ai && target != TableGame.LUDO && prefs.getBoolean("finished.${target.name}", false)
                        last.copy(difficulty = prefs.getInt("aiDefault", 1).coerceIn(0, 2), seat = if (turnabout) 1 - last.seat else last.seat)
                    }
                    SetupDialog(
                        target,
                        config,
                        replaces,
                        { setupGame = null },
                        { chosen ->
                            prefs.begin(target, chosen)
                            activeTables.remove(target)
                            kind = target
                            generation++
                            setupGame = null
                            page = Page.TABLE
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PageTransition(
    page: Page,
    animate: Boolean,
    onReturn: (Page) -> Unit,
    content: @Composable (Page) -> Unit,
) {
    var displayed by remember { mutableStateOf(page) }
    val opacity = remember { Animatable(1f) }
    val offset = with(LocalDensity.current) { 5.dp.toPx() }
    LaunchedEffect(page, animate) {
        if (!animate) {
            displayed = page
            opacity.snapTo(1f)
        } else {
            if (displayed != page) {
                opacity.animateTo(0f, tween(75))
                displayed = page
            }
            if (opacity.value < 1f) opacity.animateTo(1f, tween(135))
        }
    }
    val shown = if (animate) displayed else page
    val leaving = shown != page
    Box(
        Modifier.fillMaxSize().safeDrawingPadding().graphicsLayer {
            alpha = if (animate) opacity.value else 1f
            translationY = (1f - alpha) * offset * if (leaving) -1f else 1f
        },
        contentAlignment = Alignment.TopCenter,
    ) {
        content(shown)
        if (leaving) {
            BackHandler { onReturn(shown) }
            Spacer(Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            })
        }
    }
}

@Composable
private fun LocalTable(
    session: TableSession,
    setup: PlaySetup,
    prefs: SharedPreferences,
    onBack: () -> Unit,
    onRules: () -> Unit,
    onNew: () -> Unit,
    onEnd: () -> Unit,
    paused: Boolean,
) {
    var version by remember(session) { mutableIntStateOf(session.revision) }
    val animate = LocalMotion.current
    fun save() {
        version++
        prefs
            .edit()
            .putString(gameKey(session.game), session.encode())
            .putBoolean("finished.${session.game.name}", session.finished)
            .putInt("revision.${session.game.name}", session.revision)
            .apply()
    }
    val players = session.playerCount
    val scoreKey = LocalScores.boardKey(session.game, setup.ai, players)
    val me = readPlayerName(LocalContext.current).ifBlank { "你" }
    var scores by remember(scoreKey) {
        mutableStateOf(LocalScores.load(prefs, scoreKey, LocalScores.boardNames(session.game, setup.ai, players, if (setup.ai) me else "")))
    }
    var showScores by rememberSaveable { mutableStateOf(false) }
    val scoredKey = "scored.${session.game.name}"
    fun updateScores(change: (com.kc.board.shared.score.ScoreBook) -> Unit) {
        val next = scores.copy().also(change)
        LocalScores.save(prefs, scoreKey, next); scores = next
    }
    fun submit(action: TableAction, seat: Int): Boolean {
        val wasFinished = session.finished
        if (!session.apply(action, seat)) return false
        if (!wasFinished && session.finished && !prefs.getBoolean(scoredKey, false)) {
            updateScores { LocalScores.recordBoard(it, session.game, players, session.winnerSeat, setup.ai, setup.seat) }
            prefs.edit().putBoolean(scoredKey, true).apply()
        }
        save()
        return true
    }
    /** Taking back a finished game also withdraws the result it scored. */
    fun undone(ok: Boolean, wasFinished: Boolean) {
        if (!ok) return
        if (wasFinished && !session.finished && prefs.getBoolean(scoredKey, false)) {
            updateScores { it.retractLast() }
            prefs.edit().putBoolean(scoredKey, false).apply()
        }
        save()
    }
    val busy = remember(session) { mutableStateOf(false) }
    val aiVoice = rememberAiVoice(session)
    LaunchedEffect(session, version, setup, paused) {
        if (!paused && setup.ai && !session.finished && session.turnSeat != setup.seat) {
            val actingSeat = session.turnSeat
            val before = version
            // An undo, a new game or leaving stops the search too, not only what comes after it.
            val job = currentCoroutineContext().job
            // Let the board finish showing the previous action before the computer acts again.
            withFrameNanos { }
            snapshotFlow { busy.value }.first { !it }
            val memory = if (session.game == TableGame.XIANGQI) XiangqiMemory.decode(prefs.getString("xiangqi.memory", null)) else XiangqiMemory.EMPTY
            val choose = session.planComputerTurn(setup.difficulty, memory = memory, millis = 3500, cancelled = { !job.isActive })
            if (animate) delay(if (setup.seat in session.resignedSeats) 110 else 320)
            val useModel = !setup.brain.builtIn && session.game in com.kc.board.online.AiOpponents.supported
            val modelMove = if (useModel) aiVoice.ask(setup.brain, session.game, session.encode(), "AI · " + setup.brain.name) else null
            fun current() = version == before && session.turnSeat == actingSeat && !session.finished
            // A model move that no longer fits (or a failed model) leaves the step to the built-in computer.
            if (modelMove != null && current() && submit(modelMove, actingSeat)) return@LaunchedEffect
            if (useModel && modelMove != null && current()) aiVoice.fallback("AI 的着法无效")
            val decision = withContext(Dispatchers.Default) { choose() }
            if (decision != null && current())
                submit(decision, actingSeat)
        }
    }
    // The built-in computer remembers how it lost a xiangqi game, once for each, even if the table is left at once.
    LaunchedEffect(session, version) {
        if (!session.finished || !setup.ai || !setup.brain.builtIn || session.game != TableGame.XIANGQI) return@LaunchedEffect
        val mark = session.encode().hashCode()
        if (prefs.getInt("xiangqi.learned", 0) == mark) return@LaunchedEffect
        withContext(NonCancellable + Dispatchers.Default) {
            val next = XiangqiMemory.decode(prefs.getString("xiangqi.memory", null)).learn(session, 1 - setup.seat)
            prefs.edit().putInt("xiangqi.learned", mark).putString("xiangqi.memory", next.encode()).apply()
        }
    }
    val standing = scores.standing(session.game, if (setup.ai) LocalScores.column(setup.seat, true, setup.seat) else null)
    CompositionLocalProvider(LocalTableBusy provides busy, LocalStanding provides standing) { PlayTableView(
        session,
        version,
        if (setup.ai) setup.seat else null,
        false,
        canPlay = !session.finished,
        mode = when {
            !setup.ai -> "本地同桌"
            !setup.brain.builtIn && session.game in com.kc.board.online.AiOpponents.supported -> "人机 · AI ${setup.brain.name}"
            else -> "人机 · ${listOf("入门","标准","进阶")[setup.difficulty]}"
        },
        onAction = { intent ->
            val action =
                if (intent is TableAction.Roll) TableAction.Roll(Random.nextInt(1, 7)) else intent
            submit(action, if (setup.ai) setup.seat else session.turnSeat)
        },
        onBack = onBack,
        onRules = onRules,
        onNew = onNew,
        onUndo =
            when {
                // Between two people at one phone they settle it themselves; against the computer 五子棋 keeps to 落子无悔.
                setup.ai && (session.game == TableGame.GOMOKU || !session.canUndoToSeat(setup.seat)) -> null
                setup.ai -> ({ val was = session.finished; undone(session.undoToSeat(setup.seat), was) })
                else -> ({ val was = session.finished; undone(session.undo(), was) })
            },
        sameDeviceProfileSeat = setup.seat.takeIf { !setup.ai && session.game == TableGame.GOMOKU },
        sameDeviceName = readPlayerName(LocalContext.current),
        onScores = { showScores = true },
        onEnd = onEnd,
        paused = paused || showScores,
    ) }
    if (showScores)
        ScoreSheetDialog(
            scores, "${session.game.title}计分 · ${if (setup.ai) "人机" else "同桌"}${if (session.game == TableGame.LUDO) " $players 人" else ""}",
            locked = null, chips = false,
            onAdjust = { s, d, n -> updateScores { it.adjust(s, d, n, me, System.currentTimeMillis()) } },
            onReset = { updateScores { it.reset(me, System.currentTimeMillis()) } },
            onDismiss = { showScores = false },
        )
}

@Composable
internal fun NetworkTable(
    session: TableSession,
    canPlay: Boolean,
    onAction: (TableAction) -> Unit,
    onBack: () -> Unit,
    mySeat: Int? = null,
    revision: Int = session.revision,
    scores: RoomScores? = null,
    label: String = "附近联机",
    seatName: ((Int) -> String?)? = null,
    rematch: com.kc.board.net.RoomRematch? = null,
    onRematch: ((Boolean) -> Unit)? = null,
    asks: TableAsks? = null,
) {
    var rules by rememberSaveable { mutableStateOf(false) }
    var showScores by rememberSaveable { mutableStateOf(false) }
    if (showScores && scores != null) scores.Dialog(session.game) { showScores = false }
    if (rules) {
        BackHandler { rules = false }
        RulesPage(session.game) { rules = false }
    } else CompositionLocalProvider(LocalStanding provides scores?.book?.standing(session.game, mySeat)) {
        PlayTableView(
            session,
            revision,
            mySeat,
            true,
            canPlay,
            if (mySeat == null) "观战" else label,
            onAction,
            onBack,
            { rules = true },
            null,
            null,
            onScores = scores?.let { { showScores = true } },
            seatName = seatName,
            rematch = rematch,
            onRematch = onRematch,
            paused = showScores,
            asks = asks,
        )
    }
}

/** A room's score sheet as the room UI sees it: the shared book and what this member may do with it. */
internal class RoomScores(
    val book: com.kc.board.shared.score.ScoreBook,
    val locked: String?,
    val onAdjust: (Int, Int, String) -> Unit,
    val onReset: () -> Unit,
    val resetBlockedReason: String? = null,
    val mayAdjust: (Int) -> Boolean = { true },
    val onReport: (() -> Unit)? = null,
) {
    @Composable
    fun Dialog(game: TableGame, onDismiss: () -> Unit) =
        ScoreSheetDialog(book, "${game.title}计分 · 房间", locked,
            chips = com.kc.board.shared.deal.DealGames.usesChips(game), onAdjust, onReset, onDismiss, resetBlockedReason, mayAdjust, onReport)
}
