package com.kc.board.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.kc.board.net.Stickers
import com.kc.board.shared.image.Gif
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Why a chosen picture cannot be a sticker, in words for whoever chose it. */
internal class UnfitPicture(message: String) : Exception(message)

/**
 * A chosen picture as it goes to the account: one that moves as it is but for remarks in it, if it is small enough; any
 * other upright, without the camera's notes and as small as a sticker has to be.
 */
internal fun stickerFrom(context: Context, uri: Uri): ByteArray {
    val file = chosenBytes(context, uri, 40 * 1024 * 1024) ?: throw UnfitPicture("这张图片读不出来，请换一张")
    Gif.size(file)?.let { (w, h) ->
        val gif = Gif.read(file)
        if (gif == null && (w > Gif.MAX_SIDE || h > Gif.MAX_SIDE || w * h > Gif.MAX_POINTS) && Gif.moves(file))
            throw UnfitPicture("这张动图有 $w×$h，太大了，请换一张 640×640 以内的")
        // A single frame is a still picture like any other, and what cannot be played is one at best.
        if (gif != null && gif.count > 1) {
            val picture = gif.plain()
            if (picture.size > Stickers.MAX_BYTES) throw UnfitPicture("动图最大 ${Stickers.MAX_BYTES / 1024} KB，这张有 ${(picture.size + 1023) / 1024} KB，请换一张小一点的")
            return picture
        }
    }
    val bitmap = loadChosenImage(context, uri, Stickers.STILL_SIDE) ?: throw UnfitPicture("这张图片读不出来，请换一张")
    return stillSticker(bitmap).takeIf { Stickers.look(it) != null } ?: throw UnfitPicture("这张图片不能用作表情，请换一张")
}

/** Sixty of them may be on the screen at once, so a thumbnail keeps no more points than it shows. */
private const val THUMBNAIL = 192

/** At most [side] points long. */
internal fun Bitmap.within(side: Int): Bitmap {
    val longest = maxOf(width, height)
    return if (longest <= side) this else Bitmap.createScaledBitmap(this, maxOf(1, width * side / longest), maxOf(1, height * side / longest), true)
}

private fun Gif.first(): Bitmap {
    val player = Player().also { it.next() }
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.setPixels(player.pixels, 0, width, 0, 0, width, height) }
}

/** A sticker, all of it to be seen within [modifier]; [moving]: as it is, played round and round, otherwise a thumbnail of its first frame. */
@Composable
internal fun StickerPicture(picture: ByteArray, description: String?, modifier: Modifier = Modifier, moving: Boolean = true) {
    var shown by remember(picture) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(picture, moving) {
        val gif = withContext(Dispatchers.Default) { Gif.read(picture) }
        if (gif == null || !moving || gif.count == 1) {
            val side = if (moving) Int.MAX_VALUE else THUMBNAIL
            shown = withContext(Dispatchers.Default) { if (gif == null) decodeStill(picture, side) else gif.first().within(side).asImageBitmap() }
            return@LaunchedEffect
        }
        val player = gif.Player()
        // Two pages in turn: the one that is on the screen is never written to.
        val pages = List(2) { Bitmap.createBitmap(gif.width, gif.height, Bitmap.Config.ARGB_8888) }
        var turn = 0
        while (true) {
            val begun = TimeSource.Monotonic.markNow()
            val page = pages[turn]
            val time = withContext(Dispatchers.Default) { player.next().also { page.setPixels(player.pixels, 0, gif.width, 0, 0, gif.width, gif.height) } }
            shown = page.asImageBitmap()
            turn = 1 - turn
            delay((time - begun.elapsedNow().inWholeMilliseconds).coerceAtLeast(10))
        }
    }
    shown?.let { Image(it, description, modifier, contentScale = ContentScale.Fit) } ?: androidx.compose.foundation.layout.Spacer(modifier)
}
