package com.kc.board.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kc.board.shared.score.EveningReport
import com.kc.board.shared.score.ScoreBook
import com.kc.board.shared.score.ScoreEntry
import com.kc.board.shared.score.ScoreKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun signed(v: Int) = if (v > 0) "+$v" else v.toString()

/** How things stand at this table ([com.kc.board.shared.score.standing]), for the line under a result. */
internal val LocalStanding = compositionLocalOf<String?> { null }

/**
 * The score sheet shared by all eight games: standings, the full history (automatic results and
 * manual changes with who made them), and — for whoever may edit — a manual adjustment form.
 * In chip games an adjustment also moves the seat's chips ("补充筹码").
 */
@Composable
internal fun ScoreSheetDialog(
    book: ScoreBook,
    title: String,
    /** Why the scores cannot be changed now; null when they can. */
    locked: String?,
    chips: Boolean,
    onAdjust: (seat: Int, delta: Int, note: String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    resetBlockedReason: String? = null,
    /** Seats whose score can be changed now, for a sheet that is not [locked]. */
    mayAdjust: (seat: Int) -> Boolean = { true },
    /** In a room: opens the evening's report. */
    onReport: (() -> Unit)? = null,
) {
    val p = KBoardColors
    val editable = locked == null
    var editing by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    StudioSheet(title = title, onDismiss = onDismiss, confirm = null, onConfirm = onDismiss, cancel = "关闭", spacing = 10.dp) {
        Standings(book, chips)
        if (onReport != null && !editing) OutlinedButton(
            onClick = onReport, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = p.ink),
        ) { Text("今晚战报") }
        // An open form outlasts a hand starting or ending; it says who can be changed.
        if (editing) AdjustForm(book, chips, mayAdjust, onAdjust = { s, d, n -> onAdjust(s, d, n); editing = false }) { editing = false }
        if (editable && !editing)
            OutlinedButton(
                onClick = { editing = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = p.ink),
            ) { Text(if (chips) "补充 / 更正筹码" else "手动加减分") }
        if (locked != null && !editing) Text(locked, fontSize = 12.sp, color = p.mutedInk)
        Text("记录", fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        val history = run {
            var n = 0
            // Number the automatic results oldest-first, then show the newest on top.
            book.entries.map { e -> e to (if (e.kind == ScoreKind.RESULT) ++n else 0) }.asReversed().take(120)
        }
        if (history.isEmpty()) Text("还没有记录。每局结束后会自动记分。", color = p.mutedInk, fontSize = 13.sp)
        history.forEachIndexed { i, (entry, number) ->
            if (i > 0) HorizontalDivider(color = p.divider)
            EntryLine(book, entry, number, chips)
        }
        if (book.entries.size > 120) Text("仅显示最近 120 条", color = p.mutedInk, fontSize = 12.sp)
        if (book.carried.any { it != 0 }) Text("更早的记录已并入历史累计：" +
            book.names.indices.joinToString("，") { "${book.names[it]} ${signed(book.carried[it])}" },
            color = p.mutedInk, fontSize = 12.sp)
        // Clearing the sheet sits at the very end, away from the everyday adjust button, and still asks first.
        if (editable && !editing) {
            HorizontalDivider(color = p.divider)
            TextButton(
                onClick = { confirmReset = true }, enabled = resetBlockedReason == null,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("清零计分…", color = if (resetBlockedReason == null) p.error else p.mutedInk) }
            if (resetBlockedReason != null) Text(resetBlockedReason, fontSize = 12.sp, color = p.mutedInk)
        }
    }
    if (confirmReset)
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("清零计分？") },
            text = { Text("所有座位的总分归零，历史记录会被清空，只留下一条“清零”记录。此操作不能撤销。") },
            confirmButton = { TextButton(onClick = { confirmReset = false; onReset() }) { Text("确认清零", color = p.error) } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("取消", color = p.mutedInk) } },
        )
}

/** The evening in this room, over all games, to read here or to pass on. */
@Composable
internal fun EveningReportSheet(report: EveningReport, onDismiss: () -> Unit) {
    val p = KBoardColors
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val day = remember(report) {
        fun at(time: Long, pattern: String) = SimpleDateFormat(pattern, Locale.CHINA).format(Date(time))
        val from = at(report.from, "M月d日 HH:mm"); val to = at(report.to, "M月d日 HH:mm")
        // An evening may well end after midnight.
        if (from == to) from else from + "–" + if (at(report.from, "d") == at(report.to, "d")) to.substringAfter(' ') else to
    }
    StudioSheet(title = "今晚战报", onDismiss = onDismiss, confirm = if (copied) "已复制" else "复制文字",
        onConfirm = { copied = copyText(context, "弈叙战报", report.text(day)) }, cancel = "关闭", spacing = 10.dp) {
        Text(day, color = p.mutedInk, fontSize = 13.sp)
        report.games.forEach { Text(it, color = p.ink, fontSize = 15.sp, lineHeight = 22.sp) }
        if (report.highlights.isNotEmpty()) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.panel).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            report.highlights.forEach { line ->
                Column {
                    Text(line.substringBefore('：'), color = p.amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(line.substringAfter('：'), color = p.ink, fontSize = 15.sp, lineHeight = 21.sp)
                }
            }
        }
        SheetLink("分享…") { shareText(context, "分享战报", report.text(day)) }
    }
}

@Composable
private fun Standings(book: ScoreBook, chips: Boolean) {
    val p = KBoardColors
    val totals = book.totals
    val order = book.names.indices.sortedByDescending { totals[it] }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.panel).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            if (chips) "净输赢（已完成 ${book.rounds} 手）" else "总分（已记 ${book.rounds} 局）",
            fontSize = 12.sp, color = p.mutedInk,
        )
        order.forEachIndexed { rank, seat ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${rank + 1}", Modifier.width(22.dp), color = if (rank == 0 && totals[seat] > 0) p.amber else p.mutedInk,
                    fontWeight = FontWeight.Bold)
                Text(book.names[seat], Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    signed(totals[seat]), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                    color = when { totals[seat] > 0 -> p.jade; totals[seat] < 0 -> p.error; else -> p.ink },
                )
            }
        }
    }
}

/**
 * One history record as two lines: "第 3 手 · summary · 21:05", then each seat's change under it, green for a
 * gain and red for a loss. Rows of four seats keep the columns aligned even in the narrowest sheet.
 */
@Composable
private fun EntryLine(book: ScoreBook, entry: ScoreEntry, number: Int, chips: Boolean) {
    val p = KBoardColors
    val time = remember(entry.at) { SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(entry.at)) }
    val summary = entry.summary.withNames(book.names.size) { book.names[it] }
    val head = when (entry.kind) {
        ScoreKind.RESULT -> "第 $number ${if (chips) "手" else "局"}" + if (summary.isNotBlank()) " · $summary" else ""
        ScoreKind.ADJUST -> "调整 · $summary" + if (entry.author.isNotEmpty()) " · 由 ${entry.author} 操作" else ""
        ScoreKind.RESET -> "清零" + if (entry.author.isNotEmpty()) " · 由 ${entry.author} 操作" else ""
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            buildAnnotatedString {
                append(head)
                withStyle(SpanStyle(color = p.mutedInk, fontSize = 12.sp)) { append(" · $time") }
            },
            fontSize = 14.sp, lineHeight = 20.sp, color = p.ink,
        )
        val seats = if (entry.kind == ScoreKind.RESULT) entry.deltas.indices.toList() else entry.deltas.indices.filter { entry.deltas[it] != 0 }
        seats.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                for (seat in row) {
                    val delta = entry.deltas[seat]
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = p.mutedInk)) { append(book.names.getOrElse(seat) { "座位${seat + 1}" } + " ") }
                            withStyle(SpanStyle(color = when { delta > 0 -> p.jade; delta < 0 -> p.error; else -> p.mutedInk }, fontWeight = FontWeight.Bold)) {
                                append(signed(delta))
                            }
                        },
                        Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun AdjustForm(
    book: ScoreBook, chips: Boolean, mayAdjust: (Int) -> Boolean, onAdjust: (Int, Int, String) -> Unit, onCancel: () -> Unit,
) {
    val p = KBoardColors
    var seat by remember { mutableIntStateOf(book.names.indices.firstOrNull(mayAdjust) ?: 0) }
    val open = mayAdjust(seat)
    val presets = if (chips) listOf(100, 500, 1000, -100) else listOf(1, 2, 5, -1)
    var amount by remember { mutableStateOf(presets.first().toString()) }
    val notes = if (chips) listOf("补充筹码", "更正", "奖励") else listOf("让分", "更正", "奖励", "罚分")
    var note by remember { mutableIntStateOf(0) }
    val delta = amount.trim().toIntOrNull()?.takeIf { it != 0 && it in -ScoreBook.MAX_ADJUST..ScoreBook.MAX_ADJUST }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.panel).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("调整对象", fontSize = 12.sp, color = p.mutedInk)
        ActionChoices(book.names, seat, enabled = mayAdjust) { seat = it }
        if (!book.names.indices.all(mayAdjust)) Text("正在打的人，要等这一手结束才能调整。", fontSize = 12.sp, color = p.mutedInk)
        Text(if (chips) "筹码变化（负数为扣除）" else "分数变化（负数为扣分）", fontSize = 12.sp, color = p.mutedInk)
        ActionChoices(presets.map(::signed), presets.indexOf(delta).takeIf { it >= 0 } ?: -1) { amount = presets[it].toString() }
        OutlinedTextField(
            value = amount, onValueChange = { v -> amount = v.filter { it.isDigit() || it == '-' }.take(8) },
            label = { Text("自定义数值") }, singleLine = true,
            keyboardOptions = signedNumberKeys,
            isError = delta == null, modifier = Modifier.fillMaxWidth(),
        )
        Text("备注", fontSize = 12.sp, color = p.mutedInk)
        ActionChoices(notes, note) { note = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { delta?.let { onAdjust(seat, it, notes[note]) } }, enabled = delta != null && open,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp),
            ) {
                Text(when {
                    !open -> "结束后才能调整"
                    delta != null -> "确认 ${book.names.getOrElse(seat) { "" }} ${signed(delta)}"
                    else -> "请输入数值"
                })
            }
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消", color = p.mutedInk) }
        }
    }
}
