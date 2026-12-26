package com.kc.board.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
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
import com.kc.board.net.PictureLook
import com.kc.board.net.RoomLevel
import com.kc.board.net.Saying
import com.kc.board.net.Stickers
import com.kc.board.online.AccountStore
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A picture stays a little longer than words do, counted from when it can be seen, and is given up if it takes too long. */
private const val PICTURE_SHOWN = 4_500L
private const val PICTURE_WAIT = 10_000L
private val PICTURE_SIDE = 112.dp
private const val RECEIVED = 24

/**
 * What people at a room's table say: a bubble over their seat for some seconds. It lies above the table, so nothing moves
 * to make room for it and it takes no touches. Watchers, who have no seat, are shown at the top.
 */
internal class TableSayings(val muted: Muted = Muted()) {
    /**
     * Names this phone's owner does not want to hear, or everybody. A matter of one room, however often its page is left;
     * so are the stickers others have shown there, the latest first.
     */
    class Muted {
        val names = mutableStateListOf<String>()
        var all by mutableStateOf(false)
        val received = mutableStateListOf<String>()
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
        val picture = saying.picture
        if (!own && picture != null) {
            muted.received.remove(picture)
            muted.received.add(0, picture)
            while (muted.received.size > RECEIVED) muted.received.removeAt(muted.received.lastIndex)
        }
        shown.removeAll { it.saying.seat == saying.seat && it.saying.name == saying.name }
        shown += Shown(saying, ++count)
        if (shown.size > 6) shown.removeAt(0)
    }
}

/**
 * What the table's bar needs for its button; none at a table on one phone and in rooms on older versions.
 * [level] and [sends] are the room's as they are now; [picture] is that of a sticker shown in the room.
 */
internal class SayingControls(
    val sayings: TableSayings, val people: () -> List<String>, val onSay: (Emote) -> Unit,
    val level: () -> Int, val sends: () -> Boolean, val onShow: (String) -> Unit, val picture: suspend (String) -> ByteArray?,
    val stickers: StickerDesk,
)

/** What is under way with one's stickers. It belongs to the room's page, which stays while the waiting room gives way to a board and back. */
internal class StickerDesk(
    val note: MutableState<StickerNote?>, val adding: () -> StickerAdding, val collect: () -> (String) -> Unit, val list: () -> StickerList,
    /** The panel is told of here while it is open and shows by itself how it goes. */
    val watch: Watch,
) { class Watch { var open = false } }

@Composable
internal fun rememberStickerDesk(picture: suspend (String) -> ByteArray?): StickerDesk {
    val context = LocalContext.current
    val note = remember { mutableStateOf<StickerNote?>(null) }
    val watch = remember { StickerDesk.Watch() }
    // The panel may have closed while the system's page of pictures was in front: how it went is told all the same.
    fun tell(words: String) { if (!watch.open) android.widget.Toast.makeText(context, words, android.widget.Toast.LENGTH_SHORT).show() }
    val adding = rememberUpdatedState(rememberStickerAdding({ tell("表情加好了，在「我的」里") }) { note.value = it; if (it != null) tell(it.text) })
    val collect = rememberUpdatedState(rememberStickerCollecting(picture) { note.value = it })
    val list = rememberUpdatedState(rememberStickerList())
    return remember { StickerDesk(note, { adding.value }, { collect.value }, { list.value }, watch) }
}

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
            if (controls != null) SayingLayer(controls.sayings, controls.picture)
        }
    }
}

@Composable
private fun BoxScope.SayingLayer(sayings: TableSayings, picture: suspend (String) -> ByteArray?) {
    var origin by remember { mutableStateOf(Rect.Zero) }
    Layout(
        modifier = Modifier.matchParentSize().onGloballyPositioned { origin = it.boundsInRoot() },
        content = { for (one in sayings.shown) key(one.id) { SayingBubble(one, sayings.seats[one.saying.seat] == null, picture) { sayings.shown.remove(one) } } },
    ) { bubbles, room ->
        val margin = 6.dp.roundToPx()
        val placed = bubbles.map { it.measure(Constraints(maxWidth = (room.maxWidth - 2 * margin).coerceIn(0, 230.dp.roundToPx()))) }
        layout(room.maxWidth, room.maxHeight) {
            var top = 58.dp.roundToPx()
            placed.forEachIndexed { i, bubble ->
                val seat = sayings.shown.getOrNull(i)?.let { sayings.seats[it.saying.seat]?.rect }
                // A picture that has not arrived yet takes no room.
                if (seat == null) { bubble.place((room.maxWidth - bubble.width) / 2, top); if (bubble.height > 0) top += bubble.height + margin; return@forEachIndexed }
                // Half above the seat's upper edge, and never off the table.
                val x = (seat.center.x - origin.left).toInt() - bubble.width / 2
                val y = (seat.top - origin.top).toInt() - bubble.height / 2
                bubble.place(x.coerceIn(margin, (room.maxWidth - bubble.width - margin).coerceAtLeast(margin)),
                    y.coerceIn(margin, (room.maxHeight - bubble.height - margin).coerceAtLeast(margin)))
            }
        }
    }
}

/** Always exactly one node, so that the layer's bubbles stay in step with what was said. */
@Composable
private fun SayingBubble(one: TableSayings.Shown, named: Boolean, picture: suspend (String) -> ByteArray?, onDone: () -> Unit) {
    val key = one.saying.picture
    val emote = one.saying.emote
    when {
        key != null -> PictureBubble(one.saying.name, key, named, picture, onDone)
        emote != null -> WordBubble(one.saying.name, emote, named, onDone)
        else -> Box(Modifier)
    }
}

/** Pops up, stays [stay] milliseconds and fades. */
@Composable
private fun bubbleFrame(stay: Long, onDone: () -> Unit): Modifier {
    val motion = LocalMotion.current
    val size = remember { Animatable(if (motion) .6f else 1f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        size.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
    }
    LaunchedEffect(Unit) {
        delay(stay)
        if (motion) fade.animateTo(0f, tween(260))
        onDone()
    }
    return Modifier.graphicsLayer { scaleX = size.value; scaleY = size.value; alpha = fade.value }
        .background(StickerPaper, RoundedCornerShape(16.dp))
        .border(1.dp, Color(0x33000000), RoundedCornerShape(16.dp))
}

@Composable
private fun BubbleName(name: String) =
    Text("$name：", Modifier.widthIn(max = 110.dp), color = Color(0xFF6B6250), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun WordBubble(name: String, emote: Emote, named: Boolean, onDone: () -> Unit) {
    Row(
        bubbleFrame(Emote.SHOWN, onDone)
            .padding(horizontal = if (emote.face && !named) 7.dp else 12.dp, vertical = if (emote.face) 3.dp else 7.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = "${name}说：${emote.text}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (named) BubbleName(name)
        Text(emote.text, color = Color(0xFF2B2410), fontSize = if (emote.face) 26.sp else 14.sp, lineHeight = if (emote.face) 32.sp else 18.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Nothing at all until the picture is there; one that never comes is not shown. */
@Composable
private fun PictureBubble(name: String, key: String, named: Boolean, picture: suspend (String) -> ByteArray?, onDone: () -> Unit) {
    var arrived by remember { mutableStateOf<Pair<ByteArray, PictureLook>?>(null) }
    LaunchedEffect(Unit) {
        val got = withTimeoutOrNull(PICTURE_WAIT) {
            try {
                picture(key)?.let { bytes -> withContext(Dispatchers.Default) { Stickers.look(bytes)?.let { bytes to it } } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        if (got == null) onDone() else arrived = got
    }
    val got = arrived
    if (got == null) { Box(Modifier); return }
    val (bytes, look) = got
    val longest = maxOf(look.width, look.height).toFloat()
    // Above the picture rather than beside it: the two do not fit side by side in a bubble.
    Column(
        bubbleFrame(PICTURE_SHOWN, onDone).padding(8.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = "${name}发了一个表情" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (named) BubbleName(name)
        StickerPicture(bytes, null, Modifier.size((PICTURE_SIDE * (look.width / longest)).coerceAtLeast(1.dp), (PICTURE_SIDE * (look.height / longest)).coerceAtLeast(1.dp)))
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
    // Stickers of one's own.
    val context = LocalContext.current
    val user by remember { AccountStore.userFlow(context) }.collectAsState()
    val mine = rememberMyStickers(user?.id)
    var tab by remember { mutableIntStateOf(0) }
    var note by controls.stickers.note
    val adding = controls.stickers.adding()
    val collect = controls.stickers.collect()
    val list = controls.stickers.list()
    DisposableEffect(controls.stickers, open) { controls.stickers.watch.open = open; onDispose { controls.stickers.watch.open = false } }
    val pictures = controls.level() >= RoomLevel.ASKS
    LaunchedEffect(open, user?.id, pictures) {
        if (open && pictures && user != null) list.load()
    }
    LaunchedEffect(user?.id) { note = null }
    // The same for all three pages, so that the panel stays put between them; less on a phone held sideways.
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val page = (window - 210.dp).coerceIn(132.dp, 244.dp)
    fun close() { open = false; if (!adding.busy) note = null }
    Box {
        button { open = true; who = false }
        DropdownMenu(open, onDismissRequest = { close() }) {
            val p = KBoardColors
            fun say(emote: Emote) { if (!resting) { resting = true; close(); controls.onSay(emote) } }
            @Composable
            fun words() {
                Emote.all.filter { !it.face }.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { emote -> SayingChoice(emote.text, 14, !resting, Modifier.weight(1f)) { say(emote) } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Emote.all.filter { it.face }.forEach { emote -> SayingChoice(emote.text, 22, !resting, Modifier.weight(1f)) { say(emote) } }
                }
            }
            Column(Modifier.width(276.dp).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!who && !pictures) words()
                else if (!who) {
                    SayingTabs(tab) { tab = it; if (!adding.busy) note = null }
                    Column(Modifier.fillMaxWidth().height(page)) {
                        // A scroll of its own for each page.
                        key(tab) {
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                when {
                                    tab == 0 -> words()
                                    !controls.sends() -> StickerWords("蓝牙房间太慢，发不了图片表情；互联网和 Wi‑Fi 房间可以", modifier = Modifier.padding(vertical = 16.dp))
                                    tab == 1 -> MyStickersPage(user != null, mine, list, adding, !resting) { key ->
                                        if (!resting) { resting = true; close(); controls.onShow(key) }
                                    }
                                    else -> ReceivedStickersPage(user != null, controls.sayings.muted.received, mine.orEmpty(), controls.picture, collect)
                                }
                            }
                        }
                        // Under the page rather than in it, where it would be out of sight once the page is scrolled.
                        if (tab != 0) note?.let {
                            StickerWords(it.text, it.error, Modifier.heightIn(max = 64.dp).verticalScroll(rememberScrollState())
                                .padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
                        }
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
private fun SayingTabs(current: Int, onSelect: (Int) -> Unit) {
    val p = KBoardColors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("常用", "我的", "收到的").forEachIndexed { i, label ->
            val active = i == current
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(shape).background(if (active) p.amber else p.panel)
                    .border(1.dp, if (active) Color.Transparent else p.divider, shape)
                    .selectable(selected = active, role = Role.Tab) { onSelect(i) }.padding(horizontal = 3.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (active) p.onAccent else p.ink, fontSize = 14.sp, maxLines = 1,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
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
