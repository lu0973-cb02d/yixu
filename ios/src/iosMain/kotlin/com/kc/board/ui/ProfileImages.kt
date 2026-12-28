package com.kc.board.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.kc.board.net.Stickers
import java.io.File
import java.io.toBytes
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSLog
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation

// The iPhone's version of the Android file of the same name: same files, sizes and quality steps.

/** Reads any picture the phone can, upright and at most [maxSide] long. */
internal fun loadChosenImage(@Suppress("UNUSED_PARAMETER") context: Context, uri: Uri, maxSide: Int = 1700): Bitmap? {
    val picture = UIImage.imageWithContentsOfFile(uri.toString())
    if (picture == null) {
        // The first bytes name the kind of file, nothing of what is on it.
        val head = runCatching { File(uri.toString()).readBytes() }.getOrNull()
        NSLog("YIXU PICTURE not read: %@", if (head == null) "no file" else "${head.size} bytes, " + head.take(12).joinToString("") { b -> (b.toInt() and 0xff).toChar().let { if (it in ' '..'~') it.toString() else "." } })
        return null
    }
    val (w, h) = picture.size.useContents { width * picture.scale to height * picture.scale }
    if (w < 1 || h < 1) return null
    val scale = minOf(1.0, maxSide / max(w, h))
    val width = max(1, (w * scale).roundToInt()).toDouble()
    val height = max(1, (h * scale).roundToInt()).toDouble()
    val format = UIGraphicsImageRendererFormat().apply { this.scale = 1.0; opaque = false }
    val drawn = UIGraphicsImageRenderer(CGSizeMake(width, height), format).imageWithActions { picture.drawInRect(CGRectMake(0.0, 0.0, width, height)) }
    return UIImagePNGRepresentation(drawn)?.toBytes()?.let(::decoded)
}

private fun decoded(bytes: ByteArray): Bitmap? = runCatching {
    val image = org.jetbrains.skia.Image.makeFromEncoded(bytes)
    Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).also {
        org.jetbrains.skia.Canvas(it.skia).drawImage(image, 0f, 0f)
        it.skia.notifyPixelsChanged()
    }
}.getOrNull()

private fun jpeg(bitmap: Bitmap, quality: Int): ByteArray =
    checkNotNull(bitmap.image().encodeToData(EncodedImageFormat.JPEG, quality)) { "cannot write JPEG" }.bytes

internal fun cropBox(w: Int, h: Int, aspect: Float, zoom: Float, x: Float, y: Float): Rect {
    val baseW = minOf(w.toFloat(), h * aspect)
    val width = floor(baseW / zoom.coerceIn(1f, 4f)).toInt().coerceIn(1, w)
    val height = (width / aspect).roundToInt().coerceIn(1, h)
    val left = ((w - width) * x.coerceIn(0f, 1f)).roundToInt()
    val top = ((h - height) * y.coerceIn(0f, 1f)).roundToInt()
    return Rect(left, top, left + width, top + height)
}

private fun avatarBytes(bitmap: Bitmap): ByteArray {
    for (side in listOf(64, 48, 32)) {
        val square = Bitmap.createScaledBitmap(bitmap, side, side, true)
        for (quality in listOf(86, 71, 56)) {
            val bytes = jpeg(square, quality)
            if (bytes.size <= 4096 || side == 32 && bytes.size <= 8192) return bytes
        }
    }
    throw java.io.IOException("头像无法压缩")
}

@OptIn(ExperimentalEncodingApi::class)
internal fun saveCroppedImage(context: Context, slot: ImageSlot, bitmap: Bitmap, crop: Rect,
                             original: Bitmap = bitmap,
                             recipe: PhotoRecipe = PhotoRecipe.initial(slot, slot.aspect),
                             reuseSource: File? = null) {
    val prefs = profilePrefs(context)
    val previous = prefs.getString(slot.key, null)
    val version = java.util.UUID.randomUUID().toString()
    val master = imageAsset(context, slot, version, true)
    val display = imageAsset(context, slot, version, false)
    master.parentFile?.mkdirs()
    try {
        master.writeBytes(
            if (reuseSource != null && reuseSource.isFile) reuseSource.readBytes()
            else jpeg(renderPhoto(original, Rect(0, 0, original.width, original.height), 1700, PhotoLook(), false), 95),
        )
        val out = renderPhoto(bitmap, crop, if (slot == ImageSlot.AVATAR) 64 else 1440, recipe.look, slot == ImageSlot.AVATAR)
        val editor = prefs.edit().putString(slot.key, version).putString("recipe." + slot.name, recipe.encode())
        if (slot == ImageSlot.AVATAR) editor.putString("avatar", "j" + Base64.encode(avatarBytes(out)))
        else display.writeBytes(jpeg(out, 89))
        check(editor.commit())
    } catch (e: Exception) {
        master.delete(); display.delete()
        throw e
    }
    if (previous != null && previous != version) {
        runCatching { imageAsset(context, slot, previous, true).delete(); imageAsset(context, slot, previous, false).delete() }
    }
    dropStaleAssets(context, slot, version)
}

/** Files of [slot] left behind by an interrupted save or a failed delete; only [current] is kept. */
internal fun staleAssetNames(names: List<String>, slot: ImageSlot, current: String?): List<String> {
    val pattern = Regex("^" + slot.name.lowercase() + "-([a-f0-9-]{36})(-source)?\\.jpg$")
    return names.filter { name -> pattern.find(name)?.groupValues?.get(1)?.let { it != current } == true }
}

private fun dropStaleAssets(context: Context, slot: ImageSlot, current: String?) {
    val dir = File(context.filesDir, "board-art")
    val names = dir.list()?.toList() ?: return
    for (name in staleAssetNames(names, slot, current)) runCatching { File(dir, name).delete() }
}

internal fun removeBackground(context: Context, slot: ImageSlot) {
    val prefs = profilePrefs(context)
    prefs.edit().remove(slot.key).remove("recipe." + slot.name).apply()
    dropStaleAssets(context, slot, null)
}

@OptIn(ExperimentalEncodingApi::class)
internal fun decodeAvatar(value: String): ImageBitmap? = runCatching {
    if (!value.startsWith('j') || value.length !in 2..10925) return null
    val bytes = Base64.decode(value.substring(1))
    if (bytes.size !in 1..8192) return null
    // The size is read before anything is unpacked: a tiny file can claim to be a huge picture.
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    if (codec.width !in 1..64 || codec.height !in 1..64 || codec.encodedImageFormat != EncodedImageFormat.JPEG) return null
    org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()

/** The bytes of a chosen file as they are; null when it cannot be read or is longer than [limit]. */
internal fun chosenBytes(@Suppress("UNUSED_PARAMETER") context: Context, uri: Uri, limit: Int): ByteArray? =
    runCatching { File(uri.toString()).readBytes().takeIf { it.size in 1..limit } }.getOrNull()

/** Writes a still sticker: PNG where one can see through it, JPEG otherwise. Nothing of the camera's notes is left in either. */
internal fun stillSticker(bitmap: Bitmap): ByteArray {
    val points = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
    return if (points.any { it ushr 24 < 250 }) checkNotNull(bitmap.image().encodeToData(EncodedImageFormat.PNG)) { "cannot write PNG" }.bytes else jpeg(bitmap, 88)
}

/** A small picture that has been looked at before, see [com.kc.board.net.Stickers.look], made no longer than [side]. */
internal fun decodeStill(picture: ByteArray, side: Int): ImageBitmap? = runCatching {
    // The size as the decoder itself reads it, before anything is unpacked.
    val codec = Codec.makeFromData(Data.makeFromBytes(picture))
    if (codec.width !in 1..Stickers.MAX_STILL_SIDE || codec.height !in 1..Stickers.MAX_STILL_SIDE) return null
    decoded(picture)?.within(side)?.asImageBitmap()
}.getOrNull()

@Composable
private fun savedPicture(slot: ImageSlot, revision: String): ImageBitmap? {
    val context = LocalContext.current
    val picture by produceState<ImageBitmap?>(null, slot, revision, context) {
        value = if (revision.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching { org.jetbrains.skia.Image.makeFromEncoded(imageAsset(context, slot, revision, false).readBytes()).toComposeImageBitmap() }.getOrNull()
        }
    }
    return picture
}

@Composable
internal fun PhotoBackdrop(slot: ImageSlot, modifier: Modifier) {
    val context = LocalContext.current
    val revision = savedString(slot.key, "")
    savedPicture(slot, revision)?.let {
        Image(it, null, modifier, contentScale = ContentScale.Crop, alpha = remember(revision, slot) { PhotoRecipe.read(context, slot, slot.aspect).look.opacity })
    }
}

/** Small preview of a saved background, shaped like the stored image. */
@Composable
internal fun SlotThumbnail(slot: ImageSlot, modifier: Modifier = Modifier) {
    savedPicture(slot, savedString(slot.key, ""))?.let {
        Image(it, slot.title + "背景缩略图",
            modifier.aspectRatio((it.width.toFloat() / it.height.coerceAtLeast(1)).coerceIn(.3f, 3f)),
            contentScale = ContentScale.Crop)
    }
}
