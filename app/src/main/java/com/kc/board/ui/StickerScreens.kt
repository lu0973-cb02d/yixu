package com.kc.board.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kc.board.net.Stickers
import com.kc.board.online.AccountStore
import com.kc.board.online.OnlineException
import com.kc.board.online.Sticker
import com.kc.board.online.StickerBox
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** The ground a sticker is shown on in a bubble, and so everywhere else: drawings on clear ground are made to be seen on it. */
internal val StickerPaper = Color(0xF7FFFDF6)

/** A word about what was just done with one's stickers. */
internal class StickerNote(val text: String, val error: Boolean = false)

private val FULL = StickerNote("表情包满了，最多 ${Stickers.LIMIT} 张，先删掉几张再加", error = true)

private fun Exception.stickerWords(otherwise: String): String =
    (if (this is OnlineException || this is UnfitPicture) message else null) ?: otherwise

/** A sheet of sixty would otherwise ask the server for all of them at once. */
private val loads = Semaphore(4)

/** One's own stickers as this phone knows them; null as long as it does not. */
@Composable
internal fun rememberMyStickers(userId: Long?): List<Sticker>? {
    val context = LocalContext.current
    val list by remember(userId) { StickerBox.mine(context) }.collectAsState()
    return list
}

internal class StickerAdding(val busy: Boolean, val choose: () -> Unit)

/** Asks the server for one's own. [error]: why it did not tell, for those who have no list yet. */
internal class StickerList(val error: String?, val load: () -> Unit)

@Composable
internal fun rememberStickerList(): StickerList {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    return StickerList(error) {
        error = null
        scope.launch {
            try { StickerBox.refresh(context) } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.stickerWords("没取到，请稍后再试") }
        }
    }
}

/** In place of a list this phone does not have: that it is coming, or why not and a way to try again. */
@Composable
internal fun StickersMissing(list: StickerList) {
    if (list.error == null) StickerWords("正在取你的表情…", modifier = Modifier.padding(vertical = 16.dp))
    else {
        StickerWords(list.error, error = true, modifier = Modifier.padding(top = 16.dp))
        Text("重试", Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = list.load).heightIn(min = 44.dp).padding(vertical = 11.dp),
            color = KBoardColors.jade, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
}

/** Choosing a picture and taking it into one's own. Has to live outside whatever closes while the system's picker is up. */
@Composable
internal fun rememberStickerAdding(onAdded: () -> Unit = {}, say: (StickerNote?) -> Unit): StickerAdding {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { chosen: Uri? ->
        if (chosen != null && !busy) {
            busy = true
            say(null)
            scope.launch {
                try {
                    add(context, chosen)
                    onAdded()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    say(StickerNote(e.stickerWords("这张图片没加上，请换一张"), error = true))
                } finally {
                    busy = false
                }
            }
        }
    }
    return StickerAdding(busy) {
        if (busy) return@StickerAdding
        say(null)
        if (StickerBox.mine(context).value.orEmpty().size >= Stickers.LIMIT) say(FULL)
        else try { picker.launch(arrayOf("image/*")) } catch (_: android.content.ActivityNotFoundException) { say(StickerNote("未找到图片选择器", error = true)) }
    }
}

private suspend fun add(context: Context, chosen: Uri) {
    val picture = withContext(Dispatchers.IO) { stickerFrom(context, chosen) }
    StickerBox.add(context, picture)
}

/** Rows of [columns] equal squares; not lazy, since both places that show it scroll by themselves. */
@Composable
private fun StickerGrid(count: Int, columns: Int, cell: @Composable (Int, Modifier) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (start in 0 until count step columns) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in start until start + columns)
                if (i < count) cell(i, Modifier.weight(1f).aspectRatio(1f)) else Spacer(Modifier.weight(1f))
        }
    }
}

private val cellShape = RoundedCornerShape(12.dp)

/**
 * A still thumbnail. [onClick] is told whether the picture is there; one that could not be had is asked for again when it
 * is tapped. [mark]: null for none, otherwise whether it is ticked.
 */
@Composable
private fun StickerCell(
    key: String, load: suspend (String) -> ByteArray?, description: String, modifier: Modifier, enabled: Boolean = true,
    mark: Boolean? = null, selecting: Boolean = false, onClick: ((Boolean) -> Unit)? = null,
) {
    val p = KBoardColors
    var picture by remember(key) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(key) { mutableStateOf(false) }
    var attempt by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key, attempt) {
        if (picture != null) return@LaunchedEffect
        failed = false
        picture = try { loads.withPermit { load(key) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        failed = picture == null
    }
    val tap: () -> Unit = { val there = picture != null; if (failed) attempt++; onClick?.invoke(there) }
    val state = when { failed -> "，图片没取到，点一下重试"; picture == null -> "，正在取图片"; else -> "" }
    Box(
        modifier.alpha(if (enabled) 1f else .5f).clip(cellShape).background(StickerPaper).border(1.dp, if (selecting && mark == true) p.amber else p.divider, cellShape)
            .then(
                when {
                    selecting -> Modifier.toggleable(mark == true, enabled = enabled, role = Role.Checkbox) { tap() }
                    onClick != null || failed -> Modifier.clickable(enabled = enabled, role = Role.Button, onClick = tap)
                    else -> Modifier
                }
            )
            .semantics(mergeDescendants = true) { contentDescription = description + state },
        contentAlignment = Alignment.Center,
    ) {
        val bytes = picture
        if (bytes != null) StickerPicture(bytes, null, Modifier.fillMaxSize().padding(4.dp), moving = false)
        else if (failed) Text("重试", Modifier.clearAndSetSemantics {}, color = Color(0xFF6B6250), fontSize = 12.sp, maxLines = 1)
        if (mark != null && (mark || selecting)) Box(
            Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp).clip(CircleShape).background(if (mark) p.amber else StickerPaper)
                .border(1.dp, if (mark) p.amber else Color(0xFF6B6250), CircleShape).clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) { if (mark) Text("✓", color = p.onAccent, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun AddCell(adding: StickerAdding, modifier: Modifier) {
    val p = KBoardColors
    Box(
        modifier.clip(cellShape).background(p.panel).border(1.dp, p.divider, cellShape)
            .clickable(enabled = !adding.busy, role = Role.Button, onClick = adding.choose)
            .semantics(mergeDescendants = true) { contentDescription = if (adding.busy) "正在添加表情" else "添加表情" },
        contentAlignment = Alignment.Center,
    ) {
        if (adding.busy) CircularProgressIndicator(Modifier.size(24.dp), color = p.amber, strokeWidth = 2.dp)
        else Text("＋", Modifier.clearAndSetSemantics {}, color = p.ink, fontSize = 24.sp)
    }
}

@Composable
internal fun StickerWords(text: String, error: Boolean = false, modifier: Modifier = Modifier) {
    Text(text, modifier.fillMaxWidth(), color = if (error) KBoardColors.error else KBoardColors.mutedInk, fontSize = 13.sp, lineHeight = 19.sp,
        textAlign = TextAlign.Center)
}

/** The panel's page of one's own: a tap shows one to the room. [ready]: not within the pause after the last word. */
@Composable
internal fun MyStickersPage(signedIn: Boolean, mine: List<Sticker>?, list: StickerList, adding: StickerAdding, ready: Boolean, onShow: (String) -> Unit) {
    val context = LocalContext.current
    if (!signedIn) { StickerWords("加入服务器后，可以把自己的图片做成表情，换手机也在", modifier = Modifier.padding(vertical = 16.dp)); return }
    if (mine == null) { StickersMissing(list); return }
    StickerGrid(mine.size + 1, 4) { i, modifier ->
        if (i == 0) AddCell(adding, modifier)
        else {
            val one = mine[i - 1]
            // Sent only once the picture is here: a Wi-Fi room may ask this phone for it.
            StickerCell(one.key, { StickerBox.picture(context, it) }, "第 $i 张${if (one.kind == "gif") "动图" else ""}表情，点一下发出去",
                modifier, enabled = ready) { there -> if (there) onShow(one.key) }
        }
    }
    if (mine.isEmpty()) StickerWords("点「＋」从相册挑一张图片或动图", modifier = Modifier.padding(top = 10.dp))
}

/** The panel's page of what others have shown in this room: a tap takes one into one's own. */
@Composable
internal fun ReceivedStickersPage(
    signedIn: Boolean, received: List<String>, mine: List<Sticker>, load: suspend (String) -> ByteArray?, onCollect: (String) -> Unit,
) {
    if (received.isEmpty()) { StickerWords("别人发的表情会留在这里，点一下就能收藏", modifier = Modifier.padding(vertical = 16.dp)); return }
    if (!signedIn) StickerWords("加入服务器后，才能收藏别人的表情", modifier = Modifier.padding(bottom = 8.dp))
    val owned = remember(mine) { mine.mapTo(HashSet()) { it.key } }
    StickerGrid(received.size, 4) { i, modifier ->
        val id = received[i]
        val has = id in owned
        StickerCell(id, load, "收到的第 ${i + 1} 张表情，" + if (has) "已收藏" else "点一下收藏", modifier, mark = has) { onCollect(id) }
    }
}

/** Takes somebody else's sticker into one's own and says how it went. One at a time. */
@Composable
internal fun rememberStickerCollecting(load: suspend (String) -> ByteArray?, say: (StickerNote?) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    return collect@{ key ->
        val me = AccountStore.user(context)?.id
        val mine = StickerBox.mine(context).value.orEmpty()
        when {
            me == null -> say(StickerNote("加入服务器后才能收藏", error = true))
            mine.any { it.key == key } -> say(StickerNote("已经在你的表情包里了"))
            mine.size >= Stickers.LIMIT -> say(FULL)
            busy -> return@collect
            else -> {
                busy = true
                say(StickerNote("正在收藏"))
                scope.launch {
                    try {
                        // So that this phone has the picture should the server not: it was shown in a Wi-Fi room.
                        load(key)
                        StickerBox.collect(context, key)
                        say(if (AccountStore.user(context)?.id == me) StickerNote("收藏好了，在「我的」里") else null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        say(StickerNote(e.stickerWords("没收藏成，请稍后再试"), error = true))
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }
}

/** The account's stickers, from the settings: add some, or tick some and delete them. */
@Composable
internal fun StickerSheet(userId: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = KBoardColors
    val known = rememberMyStickers(userId)
    val mine = known.orEmpty()
    val list = rememberStickerList()
    var note by remember { mutableStateOf<StickerNote?>(null) }
    val adding = rememberStickerAdding { note = it }
    var selecting by rememberSaveable { mutableStateOf(false) }
    val ticked = remember { mutableStateListOf<String>() }
    var confirming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    LaunchedEffect(userId) { list.load() }
    // What was deleted on another phone meanwhile does not count.
    val chosen = ticked.filter { key -> mine.any { it.key == key } }
    fun leaveSelecting() { selecting = false; ticked.clear() }
    fun remove(keys: List<String>) {
        if (removing) return
        removing = true
        note = null
        scope.launch {
            try {
                StickerBox.remove(context, keys)
                leaveSelecting()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note = StickerNote(e.stickerWords("没删掉，请稍后再试"), error = true)
            } finally {
                removing = false
            }
        }
    }
    val busy = adding.busy || removing
    StudioSheet(
        title = "我的表情包",
        onDismiss = onDismiss,
        confirm = if (selecting) "删除 ${chosen.size} 张" else null,
        onConfirm = { confirming = true },
        confirmEnabled = chosen.isNotEmpty() && !busy,
        cancel = if (selecting) "取消" else "关闭",
        destructive = true,
        keepOpen = busy,
        onCancel = if (selecting) ({ leaveSelecting() }) else null,
    ) {
        if (known != null) Text("${mine.size} / ${Stickers.LIMIT} 张", color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text("最多 ${Stickers.LIMIT} 张，动图不超过 ${Stickers.MAX_BYTES / 1024} KB；跟着账号走，用身份码换手机也在", color = p.mutedInk, fontSize = 14.sp, lineHeight = 21.sp)
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = p.amber, trackColor = p.divider)
        }
        note?.let { StickerWords(it.text, it.error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (known == null) { StickersMissing(list); return@StudioSheet }
        // The list is the one this phone remembers.
        list.error?.let { StickerWords("列表没有更新：$it", error = true) }
        if (selecting) StickerWords("点图片打勾，再按下面的删除")
        else if (mine.isNotEmpty()) SheetLink("多选删除") { note = null; selecting = true }
        else StickerWords("还没有表情，点「＋」从相册挑一张图片或动图")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / 84.dp).toInt().coerceAtLeast(4)
            val first = if (selecting) 0 else 1
            StickerGrid(mine.size + first, columns) { i, modifier ->
                if (i < first) AddCell(adding, modifier)
                else {
                    val one = mine[i - first]
                    val on = one.key in ticked
                    StickerCell(
                        one.key, { StickerBox.picture(context, it) }, "第 ${i - first + 1} 张${if (one.kind == "gif") "动图" else ""}表情", modifier,
                        enabled = !removing, mark = if (selecting) on else null, selecting = selecting,
                        onClick = if (selecting) ({ _ -> if (one.key in ticked) ticked.remove(one.key) else ticked.add(one.key) }) else null,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        containerColor = p.surface, titleContentColor = p.ink, textContentColor = p.mutedInk,
        title = { Text("删除 ${chosen.size} 张表情", fontWeight = FontWeight.SemiBold) },
        text = { Text("这 ${chosen.size} 张会从账号里删掉，换手机也不会再有。", fontSize = 16.sp, lineHeight = 23.sp) },
        confirmButton = {
            TextButton(
                onClick = { confirming = false; remove(chosen) }, Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = p.error),
            ) { Text("删除", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        },
        dismissButton = {
            TextButton(
                onClick = { confirming = false }, Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = p.mutedInk),
            ) { Text("取消", fontSize = 16.sp) }
        },
    )
}
