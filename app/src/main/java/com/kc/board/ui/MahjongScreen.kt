@file:OptIn(ExperimentalLayoutApi::class)

package com.kc.board.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kc.board.shared.deal.mahjong.*
import com.kc.board.shared.table.TableGame

/**
 * The 苏州麻将 table: the other three with what they have laid down, sized so that all of it stays in sight, and the
 * viewer's tiles pinned at the bottom. A tile is thrown with two touches (the first lifts it) or with 打出. Once a hand is
 * over the cloth shows how it was counted instead.
 */
@Composable
internal fun MahjongTableView(
    view: MahjongView,
    names: List<String>,
    computers: Set<Int>,
    mode: String,
    canAct: Boolean,
    message: String,
    onMove: (MahjongMove) -> Unit,
    onBack: () -> Unit,
    onRules: () -> Unit,
    onScores: (() -> Unit)?,
    actions: List<DockAction> = emptyList(),
    menu: List<MenuEntry> = emptyList(),
    /** Nearby rooms only: show who has pressed "下一手". */
    showReady: Boolean = false,
) {
    val me = view.viewer.takeIf { it in 0..3 }
    fun nameOf(seat: Int) = names.getOrElse(seat) { "${seat + 1} 号位" }
    // Once settled the score sheet sits beside "下一手" in the settle bar instead of in the dock.
    val dock = actions + listOfNotNull(onScores?.takeUnless { view.phase == MahjongPhase.SETTLED }?.let { DockAction("计分", TableIcon.LOG, onClick = it) })
    val fullMenu = menu + MenuEntry("对局规则", onClick = onRules)
    val tiles = remember(view.myHand, view.drawn) { view.myHand + listOfNotNull(view.drawn) }
    // A lifted tile drops back whenever the hand changes, never just because another seat answered.
    var picked by remember(view.hand, tiles, view.phase) { mutableStateOf<Int?>(null) }
    val legal = if (canAct) view.actions else emptyList()
    val tap: (Int) -> Unit = { i ->
        val discard = tiles.getOrNull(i)?.let { MahjongMove.Discard(it) }
        if (picked == i && discard != null && discard in legal) { picked = null; onMove(discard) } else picked = i
    }
    Column(Modifier.fillMaxSize()) {
        TableTopBar("苏州麻将", mode, onBack, onRules)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth > maxHeight * 1.25f && maxWidth >= 560.dp
            // A small phone: the dock's icons stand beside the buttons, and the cloth gets the height.
            val low = !wide && maxHeight < 640.dp && view.phase != MahjongPhase.SETTLED
            val controls: @Composable () -> Unit = {
                MahjongControls(view, ::nameOf, me, canAct, message, tiles, picked, onMove, onScores, showReady, if (low) ({ MjIcons(dock, fullMenu) }) else null)
                if (!low) DockIcons(dock, fullMenu)
            }
            val felt: @Composable (Modifier) -> Unit = { MahjongFelt(view, ::nameOf, computers, me, tiles, picked, legal, tap, showReady, it) }
            if (wide)
                Row(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ScaledFelt(Modifier.weight(1.9f).fillMaxHeight()) { felt(it) }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState(), flingBehavior = glide()), verticalArrangement = Arrangement.Center) { controls() }
                }
            else
                Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ScaledFelt(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) { felt(it) }
                    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth()) { controls() }
                    Spacer(Modifier.height(6.dp))
                }
        }
    }
}

@Composable
private fun MahjongFelt(
    view: MahjongView,
    nameOf: (Int) -> String,
    computers: Set<Int>,
    me: Int?,
    tiles: List<Tile>,
    picked: Int?,
    legal: List<MahjongMove>,
    onTap: (Int) -> Unit,
    showReady: Boolean,
    modifier: Modifier,
) {
    FeltSurface(modifier, TableGame.MAHJONG) {
        // Lines no higher than their letters need, as [MahjongLayout] counts on: the height belongs to the tiles.
        ProvideTextStyle(LocalTextStyle.current.copy(lineHeight = 1.25.em)) { BoxWithConstraints(Modifier.fillMaxSize()) {
            val edge = if (maxHeight < 440.dp) 10.dp else 14.dp
            val sideways = maxHeight < 330.dp
            Column(Modifier.fillMaxSize().padding(horizontal = minOf(edge, 12.dp), vertical = edge), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (view.phase == MahjongPhase.SETTLED) MjResult(view, nameOf, me, showReady, Modifier.weight(1f).fillMaxWidth())
                else {
                    MjAround(view, nameOf, computers, me, Modifier.weight(1f).fillMaxWidth())
                    if (me != null) MjMySeat(view, view.seats[me], nameOf(me), tiles, picked, legal, onTap, sideways)
                }
            }
        } }
    }
}

/**
 * The others, the middle and one's own discards, set out by [MahjongLayout] so that all of it is in sight. Upright 对家 is
 * above the middle and the two at the sides below it; on a cloth wide and low the three stand in a row.
 */
@Composable
private fun MjAround(view: MahjongView, nameOf: (Int) -> String, computers: Set<Int>, me: Int?, modifier: Modifier) {
    val anchor = me ?: 0
    val right = view.seats[(anchor + 1) % 4]   // 下家
    val across = view.seats[(anchor + 2) % 4]  // 对家
    val left = view.seats[(anchor + 3) % 4]    // 上家
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier) {
        val plan = remember(view, me, maxWidth, maxHeight, fontScale) { MahjongLayout(view, me, maxWidth.value.toDouble(), maxHeight.value.toDouble(), fontScale.toDouble()) }
        val gap = Arrangement.spacedBy(MahjongLayout.GAP.dp)
        Column(if (plan.fits) Modifier.fillMaxSize() else Modifier.fillMaxSize().verticalScroll(rememberScrollState(), flingBehavior = glide()), verticalArrangement = gap) {
            val seat: @Composable (MahjongSeatView, String, Modifier) -> Unit = { s, place, m ->
                MjSeat(view, s, nameOf(s.seat), s.seat in computers, place, plan, plan.says(across = s === across || me == null && s.seat == anchor), m)
            }
            if (plan.row) {
                MjCenter(view, nameOf)
                Row(horizontalArrangement = gap) {
                    seat(left, "上家", Modifier.weight(1f)); seat(across, "对家", Modifier.weight(1f)); seat(right, "下家", Modifier.weight(1f))
                }
            } else {
                seat(across, "对家", Modifier.fillMaxWidth())
                MjCenter(view, nameOf)
                Row(horizontalArrangement = gap) { seat(left, "上家", Modifier.weight(1f)); seat(right, "下家", Modifier.weight(1f)) }
            }
            if (me == null) seat(view.seats[anchor], "", Modifier.fillMaxWidth())
            else if (plan.ownRiver) Row(Modifier.fillMaxWidth()) {
                Text("你打出的", Modifier.width(MahjongLayout.OWN_LABEL.dp), color = FeltInk.Muted, fontSize = 10.sp, maxLines = 1)
                MjLaid(view, view.seats[anchor], plan.tile.dp, sets = false)
            }
        }
    }
}

/** Exposed sets: 碰 three faces, 明杠 and 补杠 four, 暗杠 backs around one face. */
@Composable
private fun MeldRow(melds: List<Meld>, width: Dp) {
    if (melds.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        melds.forEach { meld ->
            Row(
                Modifier.background(Color.White.copy(alpha = .08f), RoundedCornerShape(5.dp)).padding(horizontal = 3.dp, vertical = 2.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "${meld.type.title} ${meld.tiles.first().label}" },
                horizontalArrangement = Arrangement.spacedBy(1.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(meld.type.title, color = FeltInk.Muted, fontSize = 9.sp, modifier = Modifier.padding(end = 2.dp))
                val face = meld.tiles.first()
                if (meld.type == MeldType.AN_GANG) for (i in 0 until 4) MahjongTile(face, width, faceUp = i == 2)
                else meld.tiles.forEach { MahjongTile(it, width) }
            }
        }
    }
}

/** Flowers sit on a gold strip with a label so they never read as discards. */
@Composable
private fun FlowerRow(flowers: List<Tile>, width: Dp) {
    if (flowers.isEmpty()) return
    Row(
        Modifier.background(FeltInk.Gold.copy(alpha = .16f), RoundedCornerShape(5.dp)).padding(horizontal = 3.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("花牌", color = FeltInk.Gold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(1.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            flowers.forEach { MahjongTile(it, width) }
        }
    }
}

/** What a seat has laid down: its sets, then its discards in order; the newest tile on the table is ringed. Room for a row is kept from the start. */
@Composable
private fun MjLaid(view: MahjongView, seat: MahjongSeatView, tile: Dp, sets: Boolean = true) {
    FlowRow(Modifier.heightIn(min = tile / MahjongLayout.RATIO.toFloat()), horizontalArrangement = Arrangement.spacedBy(1.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (sets) seat.melds.forEach { meld ->
            Row(
                Modifier.padding(end = 3.dp).background(FeltInk.Gold.copy(alpha = .26f), RoundedCornerShape(4.dp)).padding(horizontal = 2.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "${meld.type.title} ${meld.tiles.first().label}" },
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                val face = meld.tiles.first()
                if (meld.type == MeldType.AN_GANG) for (i in 0 until 4) MahjongTile(face, tile, faceUp = i == 2)
                else meld.tiles.forEach { MahjongTile(it, tile) }
            }
        }
        seat.discards.forEachIndexed { i, t -> MahjongTile(t, tile, highlight = view.latest == seat.seat && i == seat.discards.lastIndex) }
    }
}

/** One line on who it is and how they stand, then all they have laid down. */
@Composable
private fun MjSeat(view: MahjongView, seat: MahjongSeatView, name: String, computer: Boolean, place: String, plan: MahjongLayout, says: MahjongLayout.Says, modifier: Modifier) {
    FeltSeatFrame(view.active == seat.seat, modifier.sayingSeat(seat.seat)) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (place.isNotEmpty() && says != MahjongLayout.Says.NAME) Text(place, color = FeltInk.Muted, fontSize = 10.sp, maxLines = 1)
            Text(name + if (says == MahjongLayout.Says.ALL && computer && !name.startsWith("电脑") && !name.startsWith("AI")) " · 电脑" else "", Modifier.weight(1f), color = FeltInk.Ink,
                fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (seat.dealer) FeltTag("庄", gold = true, small = true)
            Text("花${seat.flowers.size}", color = FeltInk.Gold, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (says == MahjongLayout.Says.ALL) Text("${seat.handCount}张", color = FeltInk.Ink, fontSize = 10.5.sp, maxLines = 1)
            if (says != MahjongLayout.Says.NAME) Text(signedPoints(seat.score), color = FeltInk.Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        if (plan.flowers) FlowerRow(seat.flowers, MahjongLayout.flowerTile(plan.tile).dp)
        MjLaid(view, seat, plan.tile.dp)
    }
}

/** Tiles left and the newest discard, readable from anywhere, on one line of a fixed height. */
@Composable
private fun MjCenter(view: MahjongView, nameOf: (Int) -> String) {
    Row(
        Modifier.fillMaxWidth().height(MahjongLayout.MIDDLE.dp).background(Color.Black.copy(alpha = .18f), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("余 ${view.wallRemaining}", color = FeltInk.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (view.baozi) FeltTag("豹子 ×2", gold = true, small = true)
        val thrower = view.latest.takeIf { it in 0..3 }
        val last = thrower?.let { view.seats[it].discards.lastOrNull() }
        if (thrower != null && last != null)
            Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Text("${nameOf(thrower)} 打出", Modifier.weight(1f, fill = false), color = FeltInk.Ink, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                MahjongTile(last, 19.dp, highlight = true)
                Text(last.label, color = FeltInk.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        else Text(view.log.lastOrNull().orEmpty().withNames(4, nameOf), Modifier.weight(1f), color = FeltInk.Muted, fontSize = 10.5.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text("第 ${view.hand} 手", color = FeltInk.Muted, fontSize = 10.5.sp, maxLines = 1)
    }
}

@Composable
private fun MjMySeat(
    view: MahjongView, seat: MahjongSeatView, name: String, tiles: List<Tile>, picked: Int?, legal: List<MahjongMove>,
    onTap: (Int) -> Unit, sideways: Boolean,
) {
    val turn = view.active == seat.seat && view.phase == MahjongPhase.TURN
    FeltSeatFrame(turn, Modifier.fillMaxWidth().sayingSeat(seat.seat), corner = 16.dp, mine = true) {
        // Name, flowers against the threshold and points on one line: the height belongs to the tiles.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, Modifier.widthIn(max = 96.dp), color = FeltInk.Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (seat.dealer) FeltTag("庄", gold = true, small = true)
            Text(view.flowerLine, Modifier.weight(1f), color = FeltInk.Gold, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (turn) FeltTag("轮到你", turn = true)
            Text(signedPoints(seat.score), color = FeltInk.Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        if (seat.melds.isNotEmpty() || view.waits.isNotEmpty())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (seat.melds.isNotEmpty()) MeldRow(seat.melds, if (sideways) 15.dp else 18.dp)
                if (view.waits.isNotEmpty()) Text(view.waitLine, color = FeltInk.Win, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        // Room above for the lifted tile.
        MjHand(tiles, view.drawn != null, picked, sideways, Modifier.fillMaxWidth().padding(top = 8.dp)) { i -> if (turn && legal.isNotEmpty()) ({ onTap(i) }) else null }
    }
}

/** The viewer's tiles, the one just drawn set apart. One row while they stay at least 30dp wide, or on a cloth too low for two; else two. */
@Composable
private fun MjHand(tiles: List<Tile>, drawn: Boolean, picked: Int?, sideways: Boolean, modifier: Modifier, onClick: (Int) -> (() -> Unit)?) {
    BoxWithConstraints(modifier) {
        val apart = if (drawn) 8.dp else 0.dp
        val space = 2.dp
        fun widthFor(count: Int) = (maxWidth - apart - space * (count - 1)) / count.coerceAtLeast(1)
        val perRow = if (widthFor(tiles.size) >= 30.dp || sideways) tiles.size.coerceAtLeast(1) else (tiles.size + 1) / 2
        val width = widthFor(perRow).coerceAtMost(if (sideways) 34.dp else 42.dp)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.indices.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(space)) {
                    row.forEach { i ->
                        if (drawn && i == tiles.lastIndex) Spacer(Modifier.width(apart))
                        MahjongTile(tiles[i], width, selected = picked == i, onClick = onClick(i))
                    }
                }
            }
        }
    }
}

/** How the hand was counted: each winner's whole hand, the 花 line by line, then everybody's points. */
@Composable
private fun MjResult(view: MahjongView, nameOf: (Int) -> String, me: Int?, showReady: Boolean, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState(), flingBehavior = glide()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val title = when {
            view.winners.isEmpty() -> "荒庄 · 本手不计分，庄家连庄"
            view.selfDrawn -> "${nameOf(view.winners.first())} 自摸"
            else -> view.winners.joinToString("、") { nameOf(it) } + " 胡 · ${nameOf(view.discarder)} 放冲"
        }
        Text(title, Modifier.fillMaxWidth().semantics { heading() }, color = FeltInk.Gold, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        view.winners.forEachIndexed { i, w ->
            val seat = view.seats[w]
            FeltSeatFrame(false, Modifier.fillMaxWidth(), winner = true) {
                Text(nameOf(w) + "的牌", color = FeltInk.Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                MeldRow(seat.melds, 22.dp)
                WinningHand(seat.revealed.orEmpty(), view.winTile)
                FlowerRow(seat.flowers, 18.dp)
                view.breakdown.getOrNull(i)?.let { CountLines(it, nameOf) }
            }
        }
        view.seats.forEach { seat ->
            val net = view.lastResults.getOrNull(seat.seat) ?: 0
            FeltSeatFrame(false, Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (seat.seat == me) "你" else nameOf(seat.seat), Modifier.weight(1f), color = FeltInk.Ink, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (seat.dealer) FeltTag("庄", gold = true, small = true)
                    if (seat.seat == view.discarder) FeltTag("放冲", bad = true, small = true)
                    if (showReady && seat.ready) FeltTag("已准备", small = true)
                    Text("本手 ${signedPoints(net)}", color = netColor(net), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("积分 ${signedPoints(seat.score)}", color = FeltInk.Gold, fontSize = 11.sp)
                }
                // Nobody won: every hand is shown.
                if (view.winners.isEmpty()) {
                    MeldRow(seat.melds, 17.dp)
                    WinningHand(seat.revealed.orEmpty(), null)
                }
            }
        }
    }
}

/** A revealed hand; the tile that completed it stands apart, ringed. */
@Composable
private fun WinningHand(hand: List<Tile>, winTile: Tile?) {
    val rest = hand.toMutableList()
    val last = winTile?.takeIf { rest.remove(it) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tile = MahjongLayout.handTile(maxWidth.value.toDouble()).dp
        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            rest.forEach { MahjongTile(it, tile) }
            if (last != null) MahjongTile(last, tile, Modifier.padding(start = 7.dp), highlight = true)
        }
    }
}

/** The engine's "1 号位：底花 5 + 硬花 3 = 8 花 · 每家付 8 分" set out one item to a line. */
@Composable
private fun CountLines(line: String, nameOf: (Int) -> String) {
    val body = line.substringAfter("：")
    val items = body.substringBefore(" = ").split(" + ")
    val rest = body.substringAfter(" = ")
    items.forEach { item ->
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            Text(item.substringBeforeLast(' '), Modifier.weight(1f), color = FeltInk.Muted, fontSize = 12.sp)
            Text(item.substringAfterLast(' '), color = FeltInk.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    Text("合计 " + rest.substringBefore(" · "), color = FeltInk.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Text(rest.substringAfter(" · ").withNames(4, nameOf), color = FeltInk.Ink, fontSize = 12.sp)
}

@Composable
private fun MahjongControls(
    view: MahjongView,
    nameOf: (Int) -> String,
    me: Int?,
    canAct: Boolean,
    message: String,
    tiles: List<Tile>,
    picked: Int?,
    onMove: (MahjongMove) -> Unit,
    onScores: (() -> Unit)?,
    showReady: Boolean,
    icons: (@Composable () -> Unit)?,
) {
    val actions = if (canAct) view.actions else emptyList()
    val gangs = actions.filterIsInstance<MahjongMove.Gang>()
    val myTurn = me != null && view.active == me && view.phase == MahjongPhase.TURN && canAct
    val claiming = view.phase == MahjongPhase.CLAIM && MahjongMove.Pass in actions
    val chosen = picked?.let { tiles.getOrNull(it) }?.takeIf { MahjongMove.Discard(it) in actions }
    if (view.phase == MahjongPhase.SETTLED) {
        val net = me?.let { view.lastResults.getOrNull(it) }
        val heading = when {
            view.winners.isEmpty() -> "荒庄"
            me != null && me in view.winners -> if (view.selfDrawn) "你自摸了" else "你胡了"
            view.selfDrawn -> "${nameOf(view.winners.first())} 自摸"
            else -> view.winners.joinToString("、") { nameOf(it) } + " 胡牌"
        } + (net?.let { " · 你 ${signedPoints(it)}" } ?: "")
        val detail = listOf(
            message,
            if (showReady && MahjongMove.Next !in actions && view.seats.any { !it.ready }) "等待其他玩家准备下一手" else "",
        ).filter { it.isNotBlank() }.joinToString(" · ")
        SettleBar(heading, detail, "每花 ${view.rules.pointPerFlower} 分", seated = me != null && canAct, canNext = MahjongMove.Next in actions,
            onNext = { onMove(MahjongMove.Next) }, onScores = onScores)
        return
    }
    val heading = when {
        claiming -> "${nameOf(view.active)} 打出 ${view.lastDiscard?.label.orEmpty()}"
        myTurn -> if (MahjongMove.Win in actions) "可以自摸！" else "轮到你出牌"
        view.phase == MahjongPhase.CLAIM -> "等待其他玩家决定"
        else -> "${nameOf(view.active)} 出牌中"
    }
    val detail = listOf(
        message,
        when {
            myTurn && chosen != null -> "再点一次「${chosen.label}」或按「打出」"
            myTurn -> "点一张牌选中"
            claiming && MahjongMove.Win in actions -> "可以胡这张牌"
            claiming -> "要这张牌吗？"
            else -> ""
        },
    ).filter { it.isNotBlank() }.joinToString(" · ")
    TurnLine(heading, detail, Modifier.padding(top = 8.dp), oneLine = true)
    // The row keeps its height when empty, so the tiles above do not jump as buttons come and go.
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).height(56.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val cell = Modifier.weight(1f).height(56.dp)
        if (claiming) {
            TableChoice("过", null, true, cell) { onMove(MahjongMove.Pass) }
            if (MahjongMove.Peng in actions) TableChoice("碰", null, true, cell) { onMove(MahjongMove.Peng) }
            gangs.forEach { g -> TableChoice("杠", null, true, cell) { onMove(g) } }
            if (MahjongMove.Win in actions) PrimaryAction("胡", null, true, Modifier.weight(1.4f)) { onMove(MahjongMove.Win) }
        } else if (myTurn) {
            gangs.forEach { g -> TableChoice("杠", g.tile.label, true, cell) { onMove(g) } }
            val discard = { chosen?.let { onMove(MahjongMove.Discard(it)) }; Unit }
            if (MahjongMove.Win in actions) {
                TableChoice("打出", chosen?.label, chosen != null, cell, onClick = discard)
                PrimaryAction("胡", "自摸", true, Modifier.weight(1.4f)) { onMove(MahjongMove.Win) }
            } else PrimaryAction("打出", chosen?.label, chosen != null, Modifier.weight(1.4f), onClick = discard)
        } else if (icons != null) Spacer(Modifier.weight(1f))
        icons?.invoke()
    }
}

/** The dock's actions as bare icons. */
@Composable
private fun MjIcons(actions: List<DockAction>, menu: List<MenuEntry>) {
    actions.forEach { CircleIconButton(it.label, it.icon, it.onClick) }
    Box {
        var open by remember { mutableStateOf(false) }
        CircleIconButton("更多", TableIcon.MORE) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            menu.forEach { entry -> DropdownMenuItem(text = { Text(entry.label) }, onClick = { open = false; entry.onClick() }) }
        }
    }
}
