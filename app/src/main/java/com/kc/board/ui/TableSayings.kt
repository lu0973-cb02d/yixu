package com.kc.board.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kc.board.net.Emote
import com.kc.board.net.Saying
import kotlinx.coroutines.delay

/**
 * What people at a room's table say: a bubble over their seat for some seconds. It lies above the table, so nothing moves
 * to make room for it and it takes no touches. Watchers, who have no seat, are shown at the top.
 */
internal class TableSayings(val muted: Muted = Muted()) {
    /** Names this phone's owner does not want to hear, or everybody. A matter of one room, however often its page is left. */
    class Muted {
        val names = mutableStateListOf<String>()
        var all by mutableStateOf(false)
        companion object {
            private var room = ""
            private var now = Muted()
            fun of(instance: String): Muted { if (instance != room) { room = instance; now = Muted() }; return now }
        }
    }
    class Shown(val saying: Saying, val id: Int)

    /** Where a seat is on the screen now, in the root's coordinates. */
    class Spot(val rect: Rect, val owner: Any)
    val seats = HashMap<Int, Spot>()
    val shown = mutableStateListOf<Shown>()
    private var count = 0

    /** [own]: said here, which is always shown. */
    fun hear(saying: Saying, own: Boolean = false) {
        if (!own && (muted.all || saying.name in muted.names)) return
        shown.removeAll { it.saying.seat == saying.seat && it.saying.name == saying.name }
        shown += Shown(saying, ++count)
        if (shown.size > 6) shown.removeAt(0)
    }
}

/** What the table's bar needs for its button; none at a table on one phone and in rooms on older versions. */
internal class SayingControls(val sayings: TableSayings, val people: () -> List<String>, val onSay: (Emote) -> Unit)

internal val LocalSayings = staticCompositionLocalOf<SayingControls?> { null }

/** Marks a seat as the place where [seat]'s bubbles appear. */
@Composable
internal fun Modifier.sayingSeat(seat: Int): Modifier {
    val sayings = LocalSayings.current?.sayings ?: return this
    val owner = remember { Any() }
    // A game with fewer seats, or none on the screen: what is said there goes to the top.
    DisposableEffect(sayings, seat) { onDispose { if (sayings.seats[seat]?.owner === owner) sayings.seats.remove(seat) } }
    return onGloballyPositioned { sayings.seats[seat] = TableSayings.Spot(it.boundsInRoot(), owner) }
}

/** A room's table, or its waiting room, with what is said there. [controls] null: just the table. */
@Composable
internal fun SayingTable(controls: SayingControls?, modifier: Modifier = Modifier, alignment: Alignment = Alignment.TopStart, table: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSayings provides controls) {
        Box(modifier, contentAlignment = alignment) {
            table()
            if (controls != null) SayingLayer(controls.sayings)
        }
    }
}

@Composable
private fun BoxScope.SayingLayer(sayings: TableSayings) {
    var origin by remember { mutableStateOf(Rect.Zero) }
    Layout(
        modifier = Modifier.matchParentSize().onGloballyPositioned { origin = it.boundsInRoot() },
        content = { for (one in sayings.shown) key(one.id) { SayingBubble(one, sayings.seats[one.saying.seat] == null) { sayings.shown.remove(one) } } },
    ) { bubbles, room ->
        val margin = 6.dp.roundToPx()
        val placed = bubbles.map { it.measure(Constraints(maxWidth = (room.maxWidth - 2 * margin).coerceIn(0, 230.dp.roundToPx()))) }
        layout(room.maxWidth, room.maxHeight) {
            var top = 58.dp.roundToPx()
            placed.forEachIndexed { i, bubble ->
                val seat = sayings.shown.getOrNull(i)?.let { sayings.seats[it.saying.seat]?.rect }
                if (seat == null) { bubble.place((room.maxWidth - bubble.width) / 2, top); top += bubble.height + margin; return@forEachIndexed }
                // Half above the seat's upper edge, and never off the table.
                val x = (seat.center.x - origin.left).toInt() - bubble.width / 2
                val y = (seat.top - origin.top).toInt() - bubble.height / 2
                bubble.place(x.coerceIn(margin, (room.maxWidth - bubble.width - margin).coerceAtLeast(margin)),
                    y.coerceIn(margin, (room.maxHeight - bubble.height - margin).coerceAtLeast(margin)))
            }
        }
    }
}

@Composable
private fun SayingBubble(one: TableSayings.Shown, named: Boolean, onDone: () -> Unit) {
    val motion = LocalMotion.current
    val size = remember { Animatable(if (motion) .6f else 1f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        size.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
    }
    LaunchedEffect(Unit) {
        delay(Emote.SHOWN)
        if (motion) fade.animateTo(0f, tween(260))
        onDone()
    }
    val emote = one.saying.emote
    Row(
        Modifier.graphicsLayer { scaleX = size.value; scaleY = size.value; alpha = fade.value }
            .background(Color(0xF7FFFDF6), RoundedCornerShape(16.dp))
            .border(1.dp, Color(0x33000000), RoundedCornerShape(16.dp))
            .padding(horizontal = if (emote.face && !named) 7.dp else 12.dp, vertical = if (emote.face) 3.dp else 7.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = "${one.saying.name}说：${emote.text}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (named) Text(one.saying.name + "：", Modifier.widthIn(max = 110.dp), color = Color(0xFF6B6250), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(emote.text, color = Color(0xFF2B2410), fontSize = if (emote.face) 26.sp else 14.sp, lineHeight = if (emote.face) 32.sp else 18.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** The button for the table's bar and the panel under it; draws nothing where nothing can be said. */
@Composable
internal fun SayingButton(button: @Composable (open: () -> Unit) -> Unit) {
    val controls = LocalSayings.current ?: return
    var open by remember { mutableStateOf(false) }
    var who by remember { mutableStateOf(false) }
    // One's own next word has to wait as long as the room makes everybody wait.
    var resting by remember { mutableStateOf(false) }
    LaunchedEffect(resting) { if (resting) { delay(Emote.PAUSE); resting = false } }
    Box {
        button { open = true; who = false }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            val p = KBoardColors
            fun say(emote: Emote) { if (!resting) { resting = true; open = false; controls.onSay(emote) } }
            Column(Modifier.width(276.dp).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!who) {
                    Emote.all.filter { !it.face }.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { emote -> SayingChoice(emote.text, 14, !resting, Modifier.weight(1f)) { say(emote) } }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Emote.all.filter { it.face }.forEach { emote -> SayingChoice(emote.text, 22, !resting, Modifier.weight(1f)) { say(emote) } }
                    }
                }
                val muted = controls.sayings.muted
                val people = controls.people()
                if (who) people.forEach { name ->
                    val off = name in muted.names
                    SayingSwitch(name, !off) { if (off) muted.names.remove(name) else muted.names += name }
                } else SayingSwitch("看别人的表情", !muted.all) { muted.all = !muted.all }
                if (people.isNotEmpty() && !muted.all) Text(if (who) "返回" else "只关掉某个人的…",
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { who = !who }.padding(vertical = 9.dp),
                    color = p.jade, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SayingChoice(text: String, size: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = KBoardColors
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(p.panel)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) p.ink else p.mutedInk, fontSize = size.sp, maxLines = 1, textAlign = TextAlign.Center) }
}

@Composable
private fun SayingSwitch(label: String, on: Boolean, onChange: () -> Unit) {
    val p = KBoardColors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Switch, onClick = onChange).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = p.ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Switch(on, onCheckedChange = null)
    }
}
