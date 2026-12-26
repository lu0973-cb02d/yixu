package com.kc.board.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.table.TableGame

// Who the player is (name, portrait, volume) and the picture slots. Reading the pictures themselves is in ProfileImages.kt.
internal fun profilePrefs(context: Context) = context.getSharedPreferences("kboard.settings", Context.MODE_PRIVATE)
fun readPlayerName(context: Context): String =
    PlayerNickname.saved(profilePrefs(context).getString("nickname", null))
fun readPlayerAvatar(context: Context): String = profilePrefs(context).getString("avatar", "p0") ?: "p0"
fun soundVolume(context: Context): Float = profilePrefs(context).getFloat("volume", .7f).coerceIn(0f, 1f)

/**
 * AVATAR, BOARD and PAGE keep their original names because prefs keys and file names derive from
 * them. BOARD is now the shared “通用背景”; each game also has its own slot.
 * The aspect of felt (card table) slots is only a placeholder: see [slotAspect].
 */
internal enum class ImageSlot(val title: String, val aspect: Float, val game: TableGame? = null) {
    AVATAR("头像", 1f), BOARD("通用背景", 1f), PAGE("页面背景", .6f),
    GOMOKU("五子棋", 1f, TableGame.GOMOKU),
    XIANGQI("中国象棋", XIANGQI_RATIO, TableGame.XIANGQI),
    LUDO("飞行棋", 1f, TableGame.LUDO),
    BLACKJACK("21点", 1.5f, TableGame.BLACKJACK),
    ZHAJINHUA("炸金花", 1.5f, TableGame.ZHAJINHUA),
    DOUDIZHU("斗地主", 1.5f, TableGame.DOUDIZHU),
    HOLDEM("德州扑克", 1.5f, TableGame.HOLDEM),
    MAHJONG("苏州麻将", 1.5f, TableGame.MAHJONG);
    val key get() = "image." + name
    val aspectKey get() = "aspect." + name
    /** What the slot is called in dialogs and notices: “斗地主背景”, “通用背景”, “头像”. */
    val label get() = if (game != null) title + "背景" else title
    /** Card tables draw the image on felt, whose shape follows the screen. */
    val isFelt get() = game != null && game.isDeal
}

internal fun readFeltAspect(context: Context, slot: ImageSlot): Float? {
    val prefs = profilePrefs(context)
    return validStoredAspect(if (prefs.contains(slot.aspectKey)) runCatching { prefs.getFloat(slot.aspectKey, 0f) }.getOrNull() else null)
}

internal fun saveFeltAspect(context: Context, slot: ImageSlot, aspect: Float) {
    val valid = validStoredAspect(aspect) ?: return
    if (shouldStoreFeltAspect(readFeltAspect(context, slot), valid)) profilePrefs(context).edit().putFloat(slot.aspectKey, valid).apply()
}

@Composable
internal fun savedString(key: String, fallback: String): String {
    val prefs = profilePrefs(LocalContext.current)
    var result by remember(prefs, key) { mutableStateOf(prefs.getString(key, fallback) ?: fallback) }
    DisposableEffect(prefs, key) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key) result = prefs.getString(key, fallback) ?: fallback
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        result = prefs.getString(key, fallback) ?: fallback
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return result
}

private data class Stamp(val character: String, val ground: Long, val ink: Long)
private val stamps = listOf(
    Stamp("竹", 0xFF254E40, 0xFFE0EBD2), Stamp("月", 0xFF3C425E, 0xFFF3E6C5),
    Stamp("山", 0xFF6D4539, 0xFFFFE3C2), Stamp("川", 0xFF345669, 0xFFD6EDF1),
    Stamp("鹤", 0xFF674153, 0xFFF6DBDC), Stamp("松", 0xFF455735, 0xFFE4EBCE),
    Stamp("云", 0xFF586373, 0xFFF0F1E9), Stamp("星", 0xFF654F2F, 0xFFFFE6AD)
)

@Composable
fun MemberAvatar(value: String, size: Dp) {
    val stamp = stamps.getOrElse(value.removePrefix("p").toIntOrNull() ?: 0) { stamps[0] }
    val bitmap = remember(value) { decodeAvatar(value) }
    // A faint ring keeps the circle readable on cards whose colour is close to the stamp's ground.
    val ring = MaterialTheme.colorScheme.onSurface.copy(alpha = .18f)
    Box(Modifier.size(size).clip(CircleShape).background(Color(stamp.ground)).border(1.dp, ring, CircleShape),
        contentAlignment = Alignment.Center) {
        if (bitmap == null) Text(stamp.character, color = Color(stamp.ink), fontFamily = FontFamily.Serif, fontSize = (size.value * .52f).sp, maxLines = 1)
        else Image(bitmap, "自定义头像", Modifier.size(size), contentScale = ContentScale.Crop)
    }
}

@Composable
fun ProfileAvatar(size: Dp) = MemberAvatar(savedString("avatar", "p0"), size)

@Composable fun BoardBackdrop(modifier: Modifier = Modifier) = PhotoBackdrop(ImageSlot.BOARD, modifier)

/** Background of one game: its own image, else the shared “通用背景”, else nothing. */
@Composable
internal fun GameBackdrop(game: TableGame, modifier: Modifier = Modifier) {
    val own = slotForGame(game)
    val ownSet = savedString(own.key, "").isNotEmpty()
    val generalSet = savedString(ImageSlot.BOARD.key, "").isNotEmpty()
    val slot = resolveBackgroundSlot(own) { if (it == own) ownSet else generalSet } ?: return
    PhotoBackdrop(slot, modifier)
}

@Composable fun PageBackdrop(modifier: Modifier = Modifier) = PhotoBackdrop(ImageSlot.PAGE, modifier)
