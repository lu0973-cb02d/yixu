package com.kc.board.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import com.kc.board.shared.table.TableGame
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.kc.board.shared.games.ludo.*

internal val flightInk =
    listOf(Color(0xFFC4523F), Color(0xFFC9951F), Color(0xFF3B8A60), Color(0xFF3F6FA6))
private val flightTint =
    listOf(Color(0xFFF1C0B2), Color(0xFFF3DDA2), Color(0xFFBCDCC6), Color(0xFFBFD1E7))
internal val flightNames = flightNamesAll
private val ivory = Color(0xFFFFFAF0)
private val idleHangar = Color(0xFFE6DECD)

/** The printed squares wear the four colours paler, so that nothing on the board is as strong as the planes. */
private val flightField = flightInk.map { lerp(it, ivory, .4f) }
/** The planes: a coin each, in a deep tone of its colour with an ivory rim, seen at a glance on a square of the same colour too. */
private val coinFace = listOf(Color(0xFFC92F1C), Color(0xFFCB7A00), Color(0xFF14804A), Color(0xFF1F5DBA))
private val coinEdge = listOf(Color(0xFF8E1D10), Color(0xFF8F5400), Color(0xFF0B5731), Color(0xFF123F85))
private val outline = Color(0xFF2B2A26)
/** Radius of a plane's coin. */
private const val COIN = .64f
/** A plane that has arrived rests as a small coin on its arrowhead. */
private const val HOME_COIN = .4f

/** A top-view airliner, nose up, about one square long. */
private fun planePath(u: Float): Path =
    Path().apply {
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        val pts = listOf(
            .08f to -.10f, .43f to .09f, .43f to .18f, .08f to .07f, .08f to .27f, .19f to .35f, .19f to .42f, 0f to .37f,
            -.19f to .42f, -.19f to .35f, -.08f to .27f, -.08f to .07f, -.43f to .18f, -.43f to .09f, -.08f to -.10f,
        )
        moveTo(0f, -.44f * u)
        cubicTo(.06f * u, -.44f * u, .08f * u, -.37f * u, .08f * u, -.29f * u)
        pts.forEach { (x, y) -> p(x, y).let { lineTo(it.x, it.y) } }
        lineTo(-.08f * u, -.29f * u)
        cubicTo(-.08f * u, -.37f * u, -.06f * u, -.44f * u, 0f, -.44f * u)
        close()
    }

private fun headingDegrees(v: Offset) = Math.toDegrees(kotlin.math.atan2(v.x.toDouble(), -v.y.toDouble())).toFloat()

private class BoardPaints {
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
}

/** One plane: shadow, rim, face, the aircraft pointing where it flies, and its number. [k] is its size, above 1 while it is in the air. */
private fun DrawScope.coin(at: Offset, u: Float, color: Int, heading: Float, k: Float, number: Int?, plane: Path, paints: BoardPaints) {
    val r = COIN * u * k
    val rim = .11f * u * k
    drawCircle(Color(0x4A000000), r + .05f * u, at + Offset(0f, .1f * u + (k - 1f).coerceAtLeast(0f) * .5f * u))
    drawCircle(outline.copy(alpha = .75f), r + .035f * u, at)
    drawCircle(ivory, r, at)
    drawCircle(coinEdge[color], r - rim, at)
    drawCircle(coinFace[color], r - rim - .03f * u * k, at - Offset(0f, .03f * u * k))
    translate(at.x, at.y) { rotate(heading, Offset.Zero) { scale(k * 1.1f, k * 1.1f, Offset.Zero) { drawPath(plane, ivory) } } }
    if (number != null) {
        val badge = at + Offset(.47f * u, .47f * u) * k
        drawCircle(outline, .245f * u, badge)
        drawCircle(ivory, .215f * u, badge)
        label("$number", badge, .34f * u, outline, paints)
    }
}

private fun DrawScope.label(text: String, at: Offset, size: Float, color: Color, paints: BoardPaints, rotation: Float = 0f) {
    val paint = paints.text.apply { textSize = size; this.color = color.toArgb() }
    val canvas = drawContext.canvas.nativeCanvas
    canvas.save()
    canvas.rotate(rotation, at.x, at.y)
    canvas.drawText(text, at.x, at.y - (paint.ascent() + paint.descent()) / 2, paint)
    canvas.restore()
}

/** Everything printed on the board; [turns] brings the viewer's side to the bottom. It only changes when somebody leaves the game. */
private fun DrawScope.printedBoard(activeColors: Set<Int>, turns: Int) {
    val u = FlightGeometry.unit(size.width)
    val spin = turns * 90f
    fun pt(p: Offset) = FlightGeometry.toPx(FlightGeometry.rotate(p, turns), u)
    val plane = planePath(u)

    drawRect(Brush.radialGradient(listOf(Color(0xFFFBF3DF), Color(0xFFEBDDBD)), center = Offset(size.width * .5f, size.height * .45f), radius = size.width * .75f))
    // The field inside the loop is a shade lighter.
    drawRoundRect(Color(0xFFFCF7EC), FlightGeometry.toPx(Offset(2f, 2f), u), Size(13f * u, 13f * u), CornerRadius(.3f * u))
    fun shape(points: List<Offset>) = Path().apply {
        points.forEachIndexed { k, p -> pt(p).let { if (k == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        close()
    }
    val gap = Stroke(.08f * u, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    val ground = Color(0xFFF6EEDB)
    val spot = FlightGeometry.SPOT_RADIUS * u

    // Shortcuts: dashed lines from inner corner to inner corner, under the squares; arrowheads go on top later.
    val shortcutHeads = ArrayList<() -> Unit>()
    for (c in activeColors) {
        val a = pt(flightRoute[(13 * c + 18) % 52]); val b = pt(flightRoute[(13 * c + 30) % 52])
        drawLine(flightInk[c].copy(alpha = .75f), a, b, .1f * u, StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(.26f * u, .16f * u)))
        val d = (b - a) / (b - a).getDistance()
        val tip = b - d * (1.05f * u)
        val side = Offset(-d.y, d.x)
        shortcutHeads += {
            drawPath(Path().apply {
                (tip + d * (.32f * u)).let { moveTo(it.x, it.y) }
                (tip - d * (.14f * u) + side * (.24f * u)).let { lineTo(it.x, it.y) }
                (tip - d * (.14f * u) - side * (.24f * u)).let { lineTo(it.x, it.y) }
                close()
            }, flightInk[c])
        }
    }

    // Hangars and take-off points
    for (c in 0..3) {
        // A hangar turned by [turns] is the hangar of the colour that many quarters on.
        val room = FlightGeometry.hangarRect((c + turns) % 4)
        val top = FlightGeometry.toPx(room.topLeft, u)
        val extent = Size(room.width * u, room.height * u)
        val active = c in activeColors
        drawRoundRect(if (active) flightTint[c] else idleHangar.copy(alpha = .75f), top, extent, CornerRadius(.5f * u))
        drawRoundRect(if (active) flightInk[c].copy(alpha = .45f) else Color(0xFFCFC5B1), top, extent, CornerRadius(.5f * u), style = Stroke(.06f * u))
        for (id in 0..3) drawCircle(ivory.copy(alpha = if (active) .9f else .6f), FlightGeometry.SLOT_RADIUS * u, pt(hangarSlot(c, id)))
        val launch = FlightGeometry.takeOff(c)
        val ink = if (active) flightInk[c] else Color(0xFFB8AD97)
        drawPath(shape(launch), ivory)
        drawPath(shape(launch), ink, style = Stroke(.05f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.1f * u, .08f * u))))
        val at = pt(FlightGeometry.shapeCentre(launch))
        translate(at.x, at.y) { rotate(spin + headingDegrees(flightRoute[13 * c + 1] - FlightGeometry.shapeCentre(launch)), Offset.Zero) { scale(.62f, .62f, Offset.Zero) { drawPath(plane, ink.copy(alpha = .8f)) } } }
    }

    // Track: the colours repeat every four squares; a faint shape keeps them apart without colour.
    for (i in 0 until 52) {
        val c = (i + 2) % 4
        val square = shape(FlightGeometry.trackShape(i))
        drawPath(square, flightField[c])
        drawPath(square, ground, style = gap)
        val center = pt(flightRoute[i])
        drawCircle(ivory, spot, center)
        when {
            // A colour's first square carries its arrow; its shortcut square a small plane.
            i % 13 == 0 -> rotate(spin + headingDegrees(flightRoute[(i + 1) % 52] - flightRoute[i]), center) {
                drawPath(Path().apply {
                    moveTo(center.x, center.y - .24f * u); lineTo(center.x + .18f * u, center.y + .12f * u)
                    lineTo(center.x, center.y + .04f * u); lineTo(center.x - .18f * u, center.y + .12f * u); close()
                }, flightInk[i / 13])
            }
            (i + 52 - 18) % 13 == 0 -> translate(center.x, center.y) { rotate(spin + headingDegrees(flightRoute[(i + 12) % 52] - flightRoute[i]), Offset.Zero) { scale(.5f, .5f, Offset.Zero) { drawPath(plane, flightInk[c]) } } }
            else -> drawSymbol(c, center, u)
        }
    }
    // Home lanes, each ending in an arrowhead; the four arrowheads meet in the middle.
    val mid = pt(Offset(CENTER, CENTER))
    for (c in 0..3) {
        for (step in 0 until 5) {
            val cell = shape(FlightGeometry.laneShape(c, step))
            drawPath(cell, flightField[c])
            drawPath(cell, ground.copy(alpha = .55f), style = Stroke(.04f * u))
            drawCircle(ivory, spot, pt(homeLane(c, step)))
        }
        drawPath(shape(FlightGeometry.arrowHead(c)), flightField[c])
    }
    drawCircle(ivory, .2f * u, mid)
    shortcutHeads.forEach { it() }
}

private data class Placed(val key: PlaneKey, val color: Int, val at: Offset, val heading: Float, val stack: Int, val hidden: Boolean)

/** Static layout of the planes in [s]: one drawn plane per colour and square, with a stack count. */
private fun layout(s: LudoGameState, retired: Set<Int>): List<Placed> {
    val groups = LinkedHashMap<Pair<Int, Offset>, MutableList<PlaneKey>>()
    s.players.forEachIndexed { seat, p ->
        if (seat in retired) return@forEachIndexed
        val color = p.player.color.ordinal
        p.pieces.forEachIndexed { index, piece ->
            val at = piecePoint(s.rules, color, piece)
            groups.getOrPut(color to at) { mutableListOf() } += PlaneKey(seat, index)
        }
    }
    // Different colours sharing a square are nudged apart so both stay visible.
    val perSquare = groups.keys.groupBy { it.second }
    return buildList {
        for ((key, planes) in groups) {
            val (color, at) = key
            val sharing = perSquare.getValue(at)
            val nudge = if (sharing.size > 1) {
                val i = sharing.indexOf(key)
                Offset((i - (sharing.size - 1) / 2f) * .7f, (i - (sharing.size - 1) / 2f) * .4f)
            } else Offset.Zero
            val first = planes.first()
            val piece = s.players[first.seat].pieces[first.piece]
            val finished = piece.progress >= s.rules.finishProgress
            val heading = if (finished) headingDegrees(Offset(CENTER, CENTER) - at) else headingDegrees(progressHeading(s.rules, color, piece.progress))
            val stacked = !finished && piece.progress >= 0
            if (stacked) {
                planes.forEachIndexed { i, k -> add(Placed(k, color, at + nudge, heading, if (i == 0) planes.size else 1, i > 0)) }
            } else {
                planes.forEach { k -> add(Placed(k, color, at + nudge, heading, 1, false)) }
            }
        }
    }
}

@Composable
internal fun FlightBoard(
    state: LudoGameState,
    revision: Int,
    retired: Set<Int>,
    legal: List<Int>,
    chosen: Int?,
    enabled: Boolean,
    motion: FlightMotion,
    onTapPlane: (Int) -> Unit,
    onTapDestination: () -> Unit,
    /** The colour of whoever looks at the board: it is drawn turned so that colour's hangar is bottom left. */
    viewColor: Int = 0,
) {
    val turns = FlightGeometry.viewTurns(viewColor)
    val spin = turns * 90f
    val animate = LocalMotion.current
    var committedRevision by remember(motion) { mutableIntStateOf(-1) }
    var committed by remember(motion) { mutableStateOf<LudoGameState?>(null) }
    // Plays every new action once. A jump in revision (undo, restore, snapshot) snaps instead.
    LaunchedEffect(state, revision, animate) {
        val from = committed
        val step = revision == committedRevision + 1 && from != null && from.players.size == state.players.size
        committed = state
        committedRevision = revision
        if (!step) {
            motion.shown = state
            val roll = state.eventLog.lastOrNull { it is LudoEvent.Rolled } as? LudoEvent.Rolled
            motion.dieFace = roll?.value ?: 0
            motion.dieSeat = roll?.playerIndex ?: -1
            return@LaunchedEffect
        }
        motion.play(from!!, state, animate)
    }
    val shown = motion.shown ?: state
    val settled = !motion.busy && shown === state
    val placed = remember(shown, retired) { layout(shown, retired) }
    val preview = remember(state, chosen, settled, enabled) {
        if (chosen != null && settled && enabled) previewScript(state, chosen) else null
    }
    val glow = restingPulse(revision to enabled, 0f, 1f, .7f, 1100)
    val paints = remember { BoardPaints() }
    // The outline of a plane for the size the board is drawn at.
    val outlineOf = remember { arrayOfNulls<Path>(1) to floatArrayOf(0f) }
    fun remembered(u: Float): Path {
        val (path, at) = outlineOf
        path[0]?.let { if (at[0] == u) return it }
        return planePath(u).also { path[0] = it; at[0] = u }
    }
    val lately = remember(shown) {
        (shown.eventLog.lastOrNull { it is LudoEvent.Moved } as? LudoEvent.Moved)?.let { m -> m.pieceIndices.map { PlaneKey(m.playerIndex, it) } }.orEmpty().toSet()
    }
    val tapPlane by rememberUpdatedState(onTapPlane)
    val tapDestination by rememberUpdatedState(onTapDestination)
    val activeColors = remember(state.players, retired) {
        state.players.mapIndexedNotNull { i, p -> p.player.color.ordinal.takeIf { i !in retired } }.toSet()
    }
    // As the words do, the glowing hangar follows what is on screen: the next one's turn begins when this move has been seen.
    val turnColor = shown.players.getOrNull(shown.currentPlayerIndex)?.player?.color?.ordinal
    val ghostAt = preview?.second?.let { after ->
        chosen?.let { id ->
            val seat = state.currentPlayerIndex
            piecePoint(after.rules, state.players[seat].player.color.ordinal, after.players[seat].pieces[id])
        }
    }
    val description = buildString {
        append("飞行棋棋盘")
        state.players.forEachIndexed { i, p ->
            if (i in retired) return@forEachIndexed
            append("，${flightNames[p.player.color.ordinal]}到达 ${p.finishedCount}、在途 ${p.pieces.count { it.progress >= 0 && !it.isFinished }}")
        }
        if (enabled && legal.isNotEmpty()) append("；可点击发光的飞机，下方也可按编号选择")
    }
    BoardFrame(1f, description, game = TableGame.LUDO) {
        // The printed board keeps a layer of its own: while a plane flies or glows only the planes are drawn anew.
        Canvas(Modifier.fillMaxSize().graphicsLayer()) { printedBoard(activeColors, turns) }
        Canvas(
            Modifier.fillMaxSize().pointerInput(placed, legal, chosen, enabled, settled, ghostAt, state.currentPlayerIndex, turns) {
                detectTapGestures { tap ->
                    if (!enabled || !settled) return@detectTapGestures
                    val u = FlightGeometry.unit(size.width.toFloat())
                    // Back from the viewer's side to board points.
                    val local = FlightGeometry.rotate(FlightGeometry.fromPx(tap, u), 4 - turns)
                    // Never smaller than a 40dp touch target, however small the board is drawn.
                    val reach = maxOf(.85f, 20.dp.toPx() / u)
                    val best = placed
                        .filter { it.key.seat == state.currentPlayerIndex && it.key.piece in legal }
                        .minByOrNull { (it.at - local).getDistance() }
                    val planeAway = best?.let { (it.at - local).getDistance() } ?: Float.MAX_VALUE
                    val ghostAway = ghostAt?.let { (it - local).getDistance() } ?: Float.MAX_VALUE
                    // Another plane standing where the chosen one would land is what the finger is on.
                    val other = best != null && best.key.piece != chosen && planeAway <= ghostAway
                    if (!other && ghostAway < reach * .82f) { tapDestination(); return@detectTapGestures }
                    if (best != null && planeAway < reach) tapPlane(best.key.piece)
                }
            }
        ) {
            val u = FlightGeometry.unit(size.width)
            val pulse = glow.value
            // Board points are turned to the viewer's side; text stays upright because only points are turned.
            fun pt(p: Offset) = FlightGeometry.toPx(FlightGeometry.rotate(p, turns), u)
            val plane = remembered(u)
            val spot = FlightGeometry.SPOT_RADIUS * u

            // Whose turn it is: their hangar glows.
            if (turnColor != null && turnColor in activeColors) {
                val room = FlightGeometry.hangarRect((turnColor + turns) % 4)
                val top = FlightGeometry.toPx(room.topLeft, u)
                val extent = Size(room.width * u, room.height * u)
                drawRoundRect(flightInk[turnColor], top, extent, CornerRadius(.5f * u), style = Stroke(.13f * u))
                val g = .12f * u + .1f * u * pulse
                drawRoundRect(flightInk[turnColor].copy(alpha = .28f + .2f * pulse), top - Offset(g, g), Size(extent.width + 2 * g, extent.height + 2 * g), CornerRadius(.65f * u), style = Stroke(.05f * u))
            }
            val mid = pt(Offset(CENTER, CENTER))
            if (motion.burstColor >= 0) {
                val r = (.8f + 2.6f * motion.burst) * u
                drawCircle(flightInk[motion.burstColor].copy(alpha = .55f * (1 - motion.burst)), r, mid, style = Stroke(.22f * u))
                for (k in 0 until 8) {
                    val ang = Math.toRadians(k * 45.0)
                    val d = Offset(kotlin.math.cos(ang).toFloat(), kotlin.math.sin(ang).toFloat())
                    drawCircle(flightInk[motion.burstColor].copy(alpha = 1 - motion.burst), .12f * u, mid + d * r * .8f)
                }
            }

            // Preview of the chosen plane's move. Labels are drawn last so planes never cover them.
            val labels = ArrayList<() -> Unit>()
            preview?.first?.forEach { step ->
                when (step) {
                    is FlightStep.Hops -> step.points.forEachIndexed { n, p ->
                        val center = pt(p)
                        drawCircle(Color(0xFFFFF6D6), spot * 1.25f, center)
                        drawCircle(flightInk[step.color], spot * 1.25f, center, style = Stroke(.09f * u))
                        label(if (step.progresses.singleOrNull() == 0 && step.points.size == 1) "起" else "${n + 1}", center, .42f * u, flightInk[step.color], paints)
                    }
                    is FlightStep.Jump -> {
                        val a = pt(step.from); val b = pt(step.to)
                        val ctrl = towardCentre(a, b, mid, .45f)
                        drawPath(Path().apply { moveTo(a.x, a.y); quadraticTo(ctrl.x, ctrl.y, b.x, b.y) }, flightInk[step.color],
                            style = Stroke(.09f * u, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.18f * u, .12f * u))))
                        labels += { pill("跳 +4", bezier(a, ctrl, b, .5f), u, flightInk[step.color], paints) }
                    }
                    is FlightStep.Flight -> {
                        val a = pt(step.from); val v = pt(step.via); val b = pt(step.to)
                        drawPath(Path().apply { moveTo(a.x, a.y); lineTo(v.x, v.y); lineTo(b.x, b.y) }, flightInk[step.color],
                            style = Stroke(.11f * u, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.2f * u, .12f * u))))
                        labels += { pill("飞越", v, u, flightInk[step.color], paints) }
                    }
                    is FlightStep.Return -> step.from.forEach { p ->
                        val center = pt(p)
                        drawCircle(Color(0xFFB8392A), .56f * u, center, style = Stroke(.09f * u))
                        labels += { pill("撞", center + Offset(.55f * u, -.55f * u), u * .8f, Color(0xFFB8392A), paints) }
                    }
                    is FlightStep.Finish -> labels += { pill("到达", mid, u, flightInk[step.color], paints) }
                    is FlightStep.Roll -> Unit
                }
            }

            // Impact flash during a capture.
            motion.impact?.let { p ->
                val center = pt(p)
                drawCircle(Color(0xFFFFE3A3).copy(alpha = .8f * motion.impactLevel), (.4f + .9f * (1 - motion.impactLevel)) * u, center)
                drawCircle(Color(0xFFB8392A).copy(alpha = motion.impactLevel), (.5f + .9f * (1 - motion.impactLevel)) * u, center, style = Stroke(.1f * u))
            }

            // Planes: idle ones first, then the ones that can move, the chosen one and those in the air on top.
            val movingKeys = motion.overrides.keys
            // Among several on one square only the first is drawn.
            val ended = placed.filter { it.key in lately }.map { it.color to it.at }
            fun movable(k: PlaneKey) = enabled && settled && k.seat == state.currentPlayerIndex && k.piece in legal
            val ordered = placed.sortedBy {
                when { it.key in movingKeys -> 3; movable(it.key) -> if (it.key.piece == chosen) 2 else 1; else -> 0 }
            }
            for (p in ordered) {
                val moving = motion.overrides[p.key]
                if (p.hidden && moving == null) continue
                val at = pt(moving ?: p.at)
                val heading = spin + (motion.headings[p.key] ?: p.heading)
                val piece = shown.players[p.key.seat].pieces[p.key.piece]
                val home = piece.progress >= shown.rules.finishProgress && moving == null
                val movable = movable(p.key)
                val selected = movable && p.key.piece == chosen
                val k = (motion.lifts[p.key] ?: 1f) * (if (movable) 1.06f + .06f * pulse else 1f) * (if (home) HOME_COIN else 1f)
                if (movable) {
                    drawCircle(Color(0xFFFFB01F).copy(alpha = .3f + .3f * pulse), (.92f + .16f * pulse) * u, at)
                    drawCircle(if (selected) outline else Color(0xFFE58A00), (.8f + .07f * pulse) * u, at, style = Stroke(.09f * u))
                } else if ((p.color to p.at) in ended && moving == null && !home && piece.progress >= 0) {
                    // Where the last move ended.
                    drawCircle(coinFace[p.color].copy(alpha = .55f), .82f * u, at, style = Stroke(.08f * u))
                }
                if (p.stack > 1 && moving == null) drawCircle(outline.copy(alpha = .8f), COIN * u * k, at - Offset(.13f * u, .13f * u))
                if (p.stack > 1 && moving == null) drawCircle(ivory, (COIN - .04f) * u * k, at - Offset(.13f * u, .13f * u))
                coin(at, u, p.color, heading, k, if (home) null else p.key.piece + 1, plane, paints)
                if (p.stack > 1 && moving == null) {
                    // At the take-off points beside the edge it still has to be on the board.
                    val tag = Offset(maxOf(at.x - .5f * u, .37f * u), maxOf(at.y - .5f * u, .26f * u))
                    drawRoundRect(outline, tag - Offset(.33f * u, .22f * u), Size(.66f * u, .44f * u), CornerRadius(.2f * u))
                    label("×${p.stack}", tag, .34f * u, Color.White, paints)
                }
            }
            // Ghost of the destination.
            if (ghostAt != null && turnColor != null) {
                val at = pt(ghostAt)
                drawCircle(ivory.copy(alpha = .55f), .62f * u, at)
                drawCircle(coinFace[turnColor], .64f * u, at, style = Stroke(.08f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.16f * u, .11f * u))))
                translate(at.x, at.y) { drawPath(plane, coinFace[turnColor].copy(alpha = .5f)) }
            }
            labels.forEach { it() }
        }
    }
}

/** Control point of a gentle arc from [a] to [b] that bows toward the board centre. */
internal fun towardCentre(a: Offset, b: Offset, centre: Offset, bend: Float): Offset {
    val mid = (a + b) / 2f
    val n = Offset((b - a).y, -(b - a).x)
    val c1 = mid + n * bend; val c2 = mid - n * bend
    return if ((c1 - centre).getDistance() < (c2 - centre).getDistance()) c1 else c2
}

private fun DrawScope.drawSymbol(color: Int, center: Offset, u: Float) {
    val tint = flightInk[color].copy(alpha = .45f)
    val r = .13f * u
    when (color) {
        0 -> drawPath(Path().apply { moveTo(center.x, center.y - r); lineTo(center.x + r, center.y); lineTo(center.x, center.y + r); lineTo(center.x - r, center.y); close() }, tint)
        1 -> drawPath(Path().apply { moveTo(center.x, center.y - r); lineTo(center.x + r, center.y + r * .75f); lineTo(center.x - r, center.y + r * .75f); close() }, tint)
        2 -> drawRect(tint, center - Offset(r * .85f, r * .85f), Size(r * 1.7f, r * 1.7f))
        else -> drawCircle(tint, r * .85f, center)
    }
}

private fun DrawScope.pill(text: String, at: Offset, u: Float, color: Color, paints: BoardPaints) {
    val w = (.32f + .3f * text.length) * u
    drawRoundRect(color, at - Offset(w / 2, .26f * u), Size(w, .52f * u), CornerRadius(.26f * u))
    label(text, at, .32f * u, Color.White, paints)
}
