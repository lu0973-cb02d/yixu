package com.kc.board.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kc.board.shared.profile.PlayerNickname
import kotlin.math.roundToInt

/** What the profile and background blocks of the settings page need from the shared photo picker and cropper. */
internal class ImageEditor(
    val choose: (ImageSlot) -> Unit,
    val edit: (ImageSlot) -> Unit,
    val notice: (String, Boolean) -> Unit,
    val message: String,
    val nearProfile: Boolean,
)

/** Nickname, the eight preset portraits and the photo portrait. */
@Composable
internal fun ProfileFields(editor: ImageEditor) {
    val context = LocalContext.current
    val prefs = remember(context) { profilePrefs(context) }
    var name by rememberSaveable { mutableStateOf(readPlayerName(context)) }
    val selected = savedString("avatar", "p0")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        // Save stays greyed out until the nickname actually differs from the stored one.
        var storedName by remember { mutableStateOf(readPlayerName(context)) }
        val changed = PlayerNickname.saved(name) != storedName
        OutlinedTextField(
            value = name,
            onValueChange = { name = PlayerNickname.input(it) },
            label = { Text("昵称") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                TextButton(enabled = changed, onClick = {
                    name = PlayerNickname.saved(name)
                    storedName = name
                    prefs.edit().putString("nickname", name).apply()
                    editor.notice("昵称已保存", true)
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("保存") }
            }
        )
        val names = listOf("青竹", "明月", "远山", "长川", "白鹤", "山松", "浮云", "夜星")
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 4,
            horizontalArrangement = Arrangement.SpaceEvenly, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            names.forEachIndexed { i, label ->
                val id = "p" + i
                val selectedBorder = if (selected == id) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier
                Box(Modifier.size(50.dp).clip(CircleShape).then(selectedBorder)
                    .selectable(selected = selected == id, role = Role.RadioButton) {
                        prefs.edit().putString("avatar", id).apply(); editor.notice("", true)
                    }.semantics { contentDescription = label + "头像" }, contentAlignment = Alignment.Center) {
                    MemberAvatar(id, 38.dp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // The photo, when it is the portrait in use, is marked like a chosen preset.
            val photoBorder = if (selected.startsWith('j')) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier
            Box(Modifier.size(50.dp).then(photoBorder), contentAlignment = Alignment.Center) { ProfileAvatar(42.dp) }
            OutlinedButton(onClick = { editor.choose(ImageSlot.AVATAR) }) { Text("选择图片") }
            if (savedString(ImageSlot.AVATAR.key, "").isNotBlank())
                TextButton(onClick = { editor.edit(ImageSlot.AVATAR) }) { Text("编辑图片") }
        }
        if (editor.message.isNotEmpty() && editor.nearProfile) Notice(editor.message)
    }
}

/** The page and board backgrounds, then one per game behind a "按游戏设置" fold. */
@Composable
internal fun BackgroundFields(editor: ImageEditor) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        for (target in listOf(ImageSlot.BOARD, ImageSlot.PAGE)) {
            BackgroundRow(target, { editor.choose(target) }, { editor.edit(target) }) {
                removeBackground(context, target); editor.notice(target.label + "已移除", false)
            }
        }
        var gamesOpen by rememberSaveable { mutableStateOf(false) }
        val customCount = gameSlots.count { savedString(it.key, "").isNotEmpty() }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = gamesOpen, role = Role.Button) { gamesOpen = !gamesOpen },
            verticalAlignment = Alignment.CenterVertically) {
            Text("按游戏设置", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(if (customCount == 0) "未单独设置" else "已单独设置 $customCount 个", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (gamesOpen) "  收起" else "  展开", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Text("没有单独设置的游戏会使用通用背景", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (gamesOpen) Column(Modifier.fillMaxWidth().padding(start = 12.dp)) {
            for (target in gameSlots) {
                BackgroundRow(target, { editor.choose(target) }, { editor.edit(target) }) {
                    removeBackground(context, target); editor.notice(target.label + "已移除", false)
                }
            }
        }
        if (editor.message.isNotEmpty() && !editor.nearProfile) Notice(editor.message)
        Spacer(Modifier.height(6.dp))
    }
}

/** How many of the background slots hold a picture, for the summary on the folded row. */
@Composable
internal fun backgroundCount(): Int =
    (listOf(ImageSlot.BOARD, ImageSlot.PAGE) + gameSlots).count { savedString(it.key, "").isNotEmpty() }

/** The master volume slider. */
@Composable
internal fun VolumeRow() {
    val context = LocalContext.current
    val prefs = remember(context) { profilePrefs(context) }
    var volume by remember { mutableFloatStateOf(soundVolume(context)) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("音量", color = KBoardColors.ink, fontSize = 15.sp)
        SlimSlider(
            value = volume, onValueChange = { volume = it },
            onValueChangeFinished = { prefs.edit().putFloat("volume", volume).apply() },
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp).semantics { contentDescription = "主音量" }
        )
        Text((volume * 100).roundToInt().toString() + "%", color = KBoardColors.mutedInk, fontSize = 13.sp,
            modifier = Modifier.widthIn(min = 38.dp))
    }
}

@Composable
private fun Notice(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun BackgroundRow(target: ImageSlot, choose: () -> Unit, edit: () -> Unit, remove: () -> Unit) {
    val hasImage = savedString(target.key, "").isNotEmpty()
    val tight = PaddingValues(horizontal = 8.dp)
    var confirming by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(target.title, Modifier.weight(1f), maxLines = 1)
        if (hasImage && target.game != null) {
            SlotThumbnail(target, Modifier.height(32.dp).clip(RoundedCornerShape(4.dp)))
            Spacer(Modifier.width(4.dp))
        }
        if (hasImage) TextButton(onClick = edit, contentPadding = tight) { Text("编辑") }
        TextButton(onClick = choose, contentPadding = tight) { Text(if (hasImage) "更换" else "选图") }
        // Removing sits last, set apart and muted, and asks first.
        if (hasImage) TextButton(onClick = { confirming = true }, contentPadding = tight,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error.copy(alpha = .8f))) { Text("移除") }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("移除" + target.label + "？") },
        text = { Text(removalNote(target)) },
        confirmButton = { TextButton(onClick = { confirming = false; remove() },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("移除") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("保留") } },
    )
}

private fun removalNote(target: ImageSlot): String = when {
    target.game != null -> "移除后" + target.title + "改用通用背景。裁切和调节都会清除。"
    target == ImageSlot.BOARD -> "移除后，没有单独设置背景的游戏不再显示背景图。"
    else -> "移除后页面使用主题底色。"
}

/**
 * A quiet slider: a 4dp rounded track and a 16dp amber bead, instead of Material 3's thick track, tall bar thumb and
 * end dot, which looked heavy on the dark settings page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SlimSlider(
    value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f, onValueChangeFinished: (() -> Unit)? = null,
) {
    val p = KBoardColors
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val colors = SliderDefaults.colors(
        thumbColor = p.amber, activeTrackColor = p.amber, inactiveTrackColor = p.divider,
    )
    Slider(
        value = value, onValueChange = onValueChange, modifier = modifier, valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished, colors = colors, interactionSource = source,
        thumb = {
            Box(Modifier.size(16.dp).shadow(2.dp, androidx.compose.foundation.shape.CircleShape)
                .background(p.amber, androidx.compose.foundation.shape.CircleShape))
        },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state, modifier = Modifier.height(4.dp), colors = colors,
                drawStopIndicator = null, thumbTrackGapSize = 0.dp,
            )
        },
    )
}
