package com.kc.board.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

// The Android file of the same name with the iPhone's camera permission and photo picker.

@Composable
internal fun ScanRoomInvitationButton(onInvite: (RoomInvite) -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val sound = LocalStudioAudio.current
    val scope = rememberCoroutineScope()
    val latestInvite by rememberUpdatedState(onInvite)
    var open by rememberSaveable { mutableStateOf(false) }
    var live by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var denied by rememberSaveable { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    /** Which opening of the dialog a picked picture belongs to. */
    var epoch by remember { mutableIntStateOf(0) }
    fun accept(value: RoomInvite) {
        if (!open) return
        live = false
        open = false
        sound.play(StudioCue.SCAN_OK)
        if (studioPrefs(context).getBoolean("haptics", true)) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        latestInvite(value)
    }
    fun invalid(hint: String) {
        if (!open) return
        message = hint
        sound.play(StudioCue.SCAN_INVALID)
    }
    fun allowed(yes: Boolean) {
        denied = !yes
        live = yes
        message = if (yes) "" else "相机权限未开启。也可以从相册选择二维码。"
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val requested = epoch
        if (uri != null && open) scope.launch {
            reading = true
            val invite = withContext(Dispatchers.IO) { runCatching { RoomQrCodec.readPicture(uri.toString()) }.getOrNull() }
            if (!open || requested != epoch) return@launch
            reading = false
            if (invite != null) accept(invite) else invalid("未识别到弈叙房间码，请选择包含完整二维码的图片。")
        }
    }
    OutlinedButton(onClick = { epoch++; open = true; live = false; reading = false; message = ""; denied = false }) { Text("扫码加入") }
    if (open) AlertDialog(
        onDismissRequest = { open = false; live = false },
        title = { Text("扫描房间码") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (live) {
                    LiveRoomScanner(Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(12.dp)),
                        onCode = { if (open) accept(it) },
                        onInvalid = { invalid("这不是弈叙的棋桌邀请，请扫描房间中的二维码。") },
                        onError = { live = false; message = "相机暂时不可用，可以从相册选取二维码。" })
                    Text("将房间二维码放入取景框。", style = MaterialTheme.typography.bodySmall)
                } else {
                    Button(onClick = {
                        denied = false
                        message = ""
                        when (AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)) {
                            AVAuthorizationStatusAuthorized -> live = true
                            AVAuthorizationStatusNotDetermined ->
                                AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { yes -> dispatch_async(dispatch_get_main_queue()) { if (open) allowed(yes) } }
                            else -> allowed(false)
                        }
                    }, enabled = !reading) { Text("打开相机") }
                }
                OutlinedButton(onClick = { live = false; picker.launch(arrayOf("image/*")) }, enabled = !reading) {
                    Text(if (reading) "正在识别…" else "从相册识别")
                }
                if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodyMedium)
                if (denied) TextButton(onClick = ::openAppSettings) { Text("系统权限设置") }
            }
        },
        confirmButton = { TextButton(onClick = { live = false; open = false }) { Text("返回") } },
    )
}
