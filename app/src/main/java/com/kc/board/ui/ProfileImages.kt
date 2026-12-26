package com.kc.board.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.kc.board.net.Stickers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

internal fun loadChosenImage(context: Context, uri: Uri, maxSide: Int = 1700): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight).toLong() > maxSide.toLong() * sample * 3 / 2) sample *= 2
    val decoded = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val largest = max(decoded.width, decoded.height)
    val bitmap = if (largest <= maxSide) decoded else {
        val scale = maxSide.toFloat() / largest
        Bitmap.createScaledBitmap(decoded, max(1, (decoded.width * scale).roundToInt()),
            max(1, (decoded.height * scale).roundToInt()), true).also { if (it !== decoded) decoded.recycle() }
    }
    val orientation = if (Build.VERSION.SDK_INT >= 24) runCatching {
        resolver.openInputStream(uri)?.use {
            android.media.ExifInterface(it).getAttributeInt("Orientation", 1)
        }
    }.getOrNull() ?: 1 else runCatching {
        val column = android.provider.MediaStore.Images.ImageColumns.ORIENTATION
        val degrees = resolver.query(uri, arrayOf(column), null, null, null)?.use {
            if (it.moveToFirst()) it.getInt(0) else 0
        } ?: 0
        when (degrees) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
    }.getOrDefault(1)
    val matrix = Matrix().apply {
        when (orientation) {
            2 -> setScale(-1f, 1f)
            3 -> setRotate(180f)
            4 -> setScale(1f, -1f)
            5 -> { setRotate(90f); postScale(-1f, 1f) }
            6 -> setRotate(90f)
            7 -> { setRotate(-90f); postScale(-1f, 1f) }
            8 -> setRotate(-90f)
        }
    }
    return if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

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
            val stream = ByteArrayOutputStream()
            check(square.compress(Bitmap.CompressFormat.JPEG, quality, stream))
            if (stream.size() <= 4096 || side == 32 && stream.size() <= 8192) return stream.toByteArray()
        }
    }
    throw java.io.IOException("头像无法压缩")
}

private fun legacyBackground(context: Context, slot: ImageSlot) =
    AtomicFile(File(context.filesDir, "board-art/" + slot.name.lowercase() + ".jpg"))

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
    fun jpeg(file: File, data: Bitmap, quality: Int) = file.outputStream().use {
        check(data.compress(Bitmap.CompressFormat.JPEG, quality, it)); it.fd.sync()
    }
    try {
        if (reuseSource != null && reuseSource.isFile) reuseSource.copyTo(master)
        else jpeg(master, renderPhoto(original, Rect(0, 0, original.width, original.height), 1700, PhotoLook(), false), 95)
        val out = renderPhoto(bitmap, crop, if (slot == ImageSlot.AVATAR) 64 else 1440, recipe.look, slot == ImageSlot.AVATAR)
        val editor = prefs.edit().putString(slot.key, version).putString("recipe." + slot.name, recipe.encode())
        if (slot == ImageSlot.AVATAR) editor.putString("avatar", "j" + Base64.encodeToString(avatarBytes(out), Base64.NO_WRAP))
        else jpeg(display, out, 89)
        check(editor.commit())
    } catch (e: Exception) {
        master.delete(); display.delete()
        throw e
    }
    if (previous != null && previous != version) {
        runCatching { imageAsset(context, slot, previous, true).delete(); imageAsset(context, slot, previous, false).delete() }
    }
    legacyBackground(context, slot).delete()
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
    val previous = prefs.getString(slot.key, null)
    prefs.edit().remove(slot.key).remove("recipe." + slot.name).apply()
    if (previous != null) runCatching {
        imageAsset(context, slot, previous, true).delete()
        imageAsset(context, slot, previous, false).delete()
    }
    legacyBackground(context, slot).delete()
    dropStaleAssets(context, slot, null)
}

internal fun decodeAvatar(value: String): ImageBitmap? = runCatching {
    if (!value.startsWith('j') || value.length !in 2..10925) return null
    val bytes = Base64.decode(value.substring(1), Base64.NO_WRAP)
    if (bytes.size !in 1..8192) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..64 || bounds.outHeight !in 1..64 || bounds.outMimeType != "image/jpeg") return null
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

/** The bytes of a chosen file as they are; null when it cannot be read or is longer than [limit]. */
internal fun chosenBytes(context: Context, uri: Uri, limit: Int): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream(); val part = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(part)
            if (n < 0) break
            out.write(part, 0, n)
            if (out.size() > limit) return null
        }
        out.toByteArray()
    }
}.getOrNull()

/** Writes a still sticker: PNG where one can see through it, JPEG otherwise. Nothing of the camera's notes is left in either. */
internal fun stillSticker(bitmap: Bitmap): ByteArray {
    val points = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
    val clear = points.any { it ushr 24 < 250 }
    return ByteArrayOutputStream().also { bitmap.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}

/** A small picture that has been looked at before, see [com.kc.board.net.Stickers.look], made no longer than [side]. */
internal fun decodeStill(picture: ByteArray, side: Int): ImageBitmap? = runCatching {
    // The size as the decoder itself reads it, before anything is unpacked.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
    if (bounds.outWidth !in 1..Stickers.MAX_STILL_SIDE || bounds.outHeight !in 1..Stickers.MAX_STILL_SIDE) return null
    BitmapFactory.decodeByteArray(picture, 0, picture.size)?.within(side)?.asImageBitmap()
}.getOrNull()

@Composable
internal fun PhotoBackdrop(slot: ImageSlot, modifier: Modifier) {
    val context = LocalContext.current
    val revision = savedString(slot.key, "")
    val bitmap by produceState<Bitmap?>(null, slot, revision, context) {
        value = if (revision.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                val file = imageAsset(context, slot, revision, false)
                if (file.exists()) BitmapFactory.decodeFile(file.path)
                else legacyBackground(context, slot).openRead().use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop, alpha = remember(revision, slot) { PhotoRecipe.read(context, slot, slot.aspect).look.opacity }) }
}

/** Small preview of a saved background, shaped like the stored image. */
@Composable
internal fun SlotThumbnail(slot: ImageSlot, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val revision = savedString(slot.key, "")
    val bitmap by produceState<Bitmap?>(null, slot, revision, context) {
        value = if (revision.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                val file = imageAsset(context, slot, revision, false)
                if (file.exists()) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.path, bounds)
                    var sample = 1
                    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 240) sample *= 2
                    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                } else null
            }.getOrNull()
        }
    }
    bitmap?.let {
        Image(it.asImageBitmap(), slot.title + "背景缩略图",
            modifier.aspectRatio((it.width.toFloat() / it.height.coerceAtLeast(1)).coerceIn(.3f, 3f)),
            contentScale = ContentScale.Crop)
    }
}
