package com.kc.board.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Owns the image picker, the crop/adjust dialog and the last notice, and hands [content] the means to start
 * them; the profile block and the background block live in different cards but share this one picker.
 */
@Composable
internal fun WithImageEditor(content: @Composable (ImageEditor) -> Unit) {
    val context = LocalContext.current
    var slotName by rememberSaveable { mutableStateOf(ImageSlot.AVATAR.name) }
    var uri by rememberSaveable { mutableStateOf<String?>(null) }
    var editingStored by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    // Notices appear next to what they are about: the profile block or the background block.
    var messageNearProfile by rememberSaveable { mutableStateOf(true) }
    fun notice(text: String, profile: Boolean) { message = text; messageNearProfile = profile }
    val slot = ImageSlot.valueOf(slotName)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { chosen ->
        if (chosen != null) { message = ""; editingStored = false; uri = chosen.toString() }
    }
    fun choose(target: ImageSlot) {
        slotName = target.name
        try { picker.launch(arrayOf("image/*")) } catch (_: android.content.ActivityNotFoundException) { notice("未找到图片选择器", target == ImageSlot.AVATAR) }
    }
    fun edit(target: ImageSlot) {
        val source = editorSource(context, target) ?: return
        slotName = target.name; editingStored = true; uri = Uri.fromFile(source).toString()
    }
    content(ImageEditor(::choose, ::edit, ::notice, message, messageNearProfile))
    uri?.let { source ->
        CropProfilePhoto(source, slot, editingStored, { uri = null }) { ok ->
            uri = null
            notice(if (ok) slot.label + "已保存" else "图片读取或写入失败，请换一张图片重试", slot == ImageSlot.AVATAR)
        }
    }
}

@Composable
private fun CropProfilePhoto(uri: String, slot: ImageSlot, editingStored: Boolean, cancel: () -> Unit, done: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by remember(uri) { mutableStateOf<Bitmap?>(null) }
    val window = LocalWindowInfo.current.containerSize
    val initial = remember(uri) {
        val aspect = slotAspect(slot, readFeltAspect(context, slot), window.width, window.height)
        if (editingStored) PhotoRecipe.read(context, slot, aspect) else PhotoRecipe.initial(slot, aspect)
    }
    val aspect = initial.aspect
    var adjustments by rememberSaveable(uri) { mutableStateOf(false) }
    var brightness by rememberSaveable(uri) { mutableFloatStateOf(initial.look.brightness) }
    var contrast by rememberSaveable(uri) { mutableFloatStateOf(initial.look.contrast) }
    var saturation by rememberSaveable(uri) { mutableFloatStateOf(initial.look.saturation) }
    var blur by rememberSaveable(uri) { mutableFloatStateOf(initial.look.blur) }
    var opacity by rememberSaveable(uri) { mutableFloatStateOf(initial.look.opacity) }
    val look = PhotoLook(brightness, contrast, saturation, blur, opacity)
    var rotation by rememberSaveable(uri) { mutableIntStateOf(initial.rotation) }
    var zoom by rememberSaveable(uri, rotation) { mutableFloatStateOf(initial.zoom) }
    var focusX by rememberSaveable(uri, rotation) { mutableFloatStateOf(initial.x) }
    var focusY by rememberSaveable(uri, rotation) { mutableFloatStateOf(initial.y) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(uri) {
        original = withContext(Dispatchers.IO) { runCatching { loadChosenImage(context, Uri.parse(uri)) }.getOrNull() }
        if (original == null) done(false)
    }
    var rotated by remember(original, rotation) { mutableStateOf<Bitmap?>(if (rotation == 0) original else null) }
    LaunchedEffect(original, rotation) {
        rotated = original?.let {
            if (rotation == 0) it else withContext(Dispatchers.Default) {
                Bitmap.createBitmap(it, 0, 0, it.width, it.height, Matrix().apply { setRotate(rotation * 90f) }, true)
            }
        }
    }
    val image = rotated
    val goBack: () -> Unit = {
        if (!busy) {
            if (adjustments) adjustments = false else cancel()
        }
    }
    AlertDialog(
        onDismissRequest = goBack, title = { Text((if (adjustments) "调节" else "裁切") + slot.label) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), flingBehavior = glide()), horizontalAlignment = Alignment.CenterHorizontally) {
                if (image == null) CircularProgressIndicator()
                else if (adjustments) {
                    val preview by produceState<Bitmap?>(null, image, look, zoom, focusX, focusY) {
                        kotlinx.coroutines.delay(35)
                        val area = cropBox(image.width, image.height, aspect, zoom, focusX, focusY)
                        value = withContext(Dispatchers.Default) { renderPhoto(image, area, 280, look, slot == ImageSlot.AVATAR) }
                    }
                    val shape = if (slot == ImageSlot.AVATAR) CircleShape else RoundedCornerShape(10.dp)
                    val ground = when {
                        slot.isFelt -> Color(0xff0d3b2c)
                        slot == ImageSlot.PAGE || slot == ImageSlot.AVATAR -> MaterialTheme.colorScheme.background
                        else -> Color(0xffeddfbf)
                    }
                    Box(Modifier.widthIn(max = previewWidth(aspect, 165f, 200f).dp).fillMaxWidth()
                        .aspectRatio(aspect).clip(shape).background(ground)) {
                        preview?.let { Image(it.asImageBitmap(), "调节预览", Modifier.fillMaxSize(),
                            alpha = if (slot == ImageSlot.AVATAR) 1f else opacity) }
                    }
                    LookSlider("明度", brightness, .4f..1.6f) { brightness = it }
                    LookSlider("对比度", contrast, .4f..1.8f) { contrast = it }
                    LookSlider("饱和度", saturation, 0f..2f) { saturation = it }
                    LookSlider("模糊", blur, 0f..12f) { blur = it }
                    // A portrait is always drawn solid, so it has no opacity to set.
                    if (slot != ImageSlot.AVATAR) LookSlider("不透明度", opacity, 0f..1f) { opacity = it }
                    val plain = PhotoLook(opacity = defaultOpacity(slot))
                    TextButton(enabled = look != plain, onClick = {
                        brightness = plain.brightness; contrast = plain.contrast; saturation = plain.saturation
                        blur = plain.blur; opacity = plain.opacity
                    }) { Text("恢复默认") }
                } else {
                    val bitmap = remember(image) { image.asImageBitmap() }
                    val shape = if (slot == ImageSlot.AVATAR) CircleShape else RoundedCornerShape(12.dp)
                    Canvas(Modifier.widthIn(max = previewWidth(aspect, 240f, 300f).dp)
                        .fillMaxWidth().aspectRatio(aspect).clip(shape)
                        .semantics { contentDescription = "裁切预览，拖动可移动图片" }
                        .pointerInput(image, slot) {
                            detectTransformGestures { _, pan, scale, _ ->
                                zoom = (zoom * scale).coerceIn(1f, 4f)
                                val area = cropBox(image.width, image.height, aspect, zoom, focusX, focusY)
                                if (image.width > area.width() && size.width > 0)
                                    focusX = (focusX - pan.x * area.width() / (size.width.toFloat() * (image.width - area.width()))).coerceIn(0f, 1f)
                                if (image.height > area.height() && size.height > 0)
                                    focusY = (focusY - pan.y * area.height() / (size.height.toFloat() * (image.height - area.height()))).coerceIn(0f, 1f)
                            }
                        }) {
                        val area = cropBox(image.width, image.height, aspect, zoom, focusX, focusY)
                        drawImage(bitmap, srcOffset = IntOffset(area.left, area.top), srcSize = IntSize(area.width(), area.height()),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
                    }
                    Text("拖动调整位置，双指可缩放", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("缩放", Modifier.width(40.dp), style = MaterialTheme.typography.bodySmall)
                        Text("−", style = MaterialTheme.typography.titleMedium)
                        SlimSlider(value = zoom, onValueChange = { zoom = it }, valueRange = 1f..4f,
                            modifier = Modifier.weight(1f).padding(horizontal = 6.dp).semantics { contentDescription = "缩放" })
                        Text("+", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(onClick = { rotation = (rotation + 1) % 4 }, enabled = !busy) { Text("旋转 90°") }
                }
            }
        },
        confirmButton = {
            Button(enabled = image != null && !busy, onClick = {
                val source = image ?: return@Button
                if (!adjustments) { adjustments = true; return@Button }
                val master = original ?: return@Button
                val recipe = PhotoRecipe(zoom, focusX, focusY, rotation, aspect, look)
                busy = true
                val area = cropBox(source.width, source.height, aspect, zoom, focusX, focusY)
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { saveCroppedImage(context, slot, source, area, master, recipe, if (editingStored) editorSource(context, slot) else null) }.isSuccess }
                    done(ok)
                }
            }) { Text(if (busy) "保存中…" else if (adjustments) "使用图片" else "下一步") }
        },
        dismissButton = {
            Row {
                // From the adjust step the whole edit can still be dropped in one tap.
                if (adjustments) TextButton(enabled = !busy, onClick = cancel) { Text("取消") }
                TextButton(enabled = !busy, onClick = goBack) { Text(if (adjustments) "返回裁切" else "取消") }
            }
        }
    )
}

@Composable
private fun LookSlider(label: String, value: Float, bounds: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(64.dp), style = MaterialTheme.typography.bodySmall)
        SlimSlider(value = value, onValueChange = onChange, valueRange = bounds,
            modifier = Modifier.weight(1f).semantics { contentDescription = label })
    }
}

