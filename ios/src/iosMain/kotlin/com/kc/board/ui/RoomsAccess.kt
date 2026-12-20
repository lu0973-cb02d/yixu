package com.kc.board.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.kc.board.net.NearbyTransport
import platform.CoreBluetooth.*
import platform.darwin.NSObject

internal enum class RoomOperation { SEARCH, FIND_CODE, HOST, JOIN, RECONNECT }

/** Goes on once the phone can do what the room needs: for Bluetooth, permission (the iPhone asks by itself) and the switch. */
@Composable
internal fun RoomAccess(
    transport: NearbyTransport,
    operation: RoomOperation,
    onReady: () -> Unit,
    onCancel: () -> Unit,
) {
    val latestReady by rememberUpdatedState(onReady)
    val latestCancel by rememberUpdatedState(onCancel)
    if (transport != NearbyTransport.BLE) {
        LaunchedEffect(transport, operation) { latestReady() }
        return
    }
    var state by remember(operation) { mutableStateOf(CBManagerStateUnknown) }
    val radio = remember(operation) { Radio { state = it } }
    DisposableEffect(radio) { onDispose { radio.close() } }
    LaunchedEffect(radio, state) { if (state == CBManagerStatePoweredOn) latestReady() }
    val (title, detail) = when (state) {
        CBManagerStateUnauthorized -> "允许使用蓝牙" to "在系统设置里允许弈叙使用蓝牙，再继续连接棋桌。"
        CBManagerStatePoweredOff -> "打开蓝牙" to "在控制中心或系统设置打开蓝牙，就可以继续连接附近的棋友。"
        CBManagerStateUnsupported -> "这台设备无法使用低功耗蓝牙" to "两台设备连接同一 Wi-Fi 或热点后，可以使用 Wi-Fi / 热点联机。"
        else -> return
    }
    AlertDialog(
        onDismissRequest = { latestCancel() },
        title = { Text(title) },
        text = { Text(detail) },
        confirmButton = {
            if (state == CBManagerStateUnauthorized) TextButton(onClick = ::openAppSettings) { Text("打开设置") }
            else TextButton(onClick = { latestCancel() }) { Text("返回") }
        },
        dismissButton = if (state != CBManagerStateUnauthorized) null else { { TextButton(onClick = { latestCancel() }) { Text("取消") } } },
    )
}

private class Radio(private val changed: (CBManagerState) -> Unit) : NSObject(), CBCentralManagerDelegateProtocol {
    private val manager = CBCentralManager(this, null, mapOf<Any?, Any?>(CBCentralManagerOptionShowPowerAlertKey to false))
    override fun centralManagerDidUpdateState(central: CBCentralManager) = changed(central.state)
    fun close() { manager.delegate = null }
}
