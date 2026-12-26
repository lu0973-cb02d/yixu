package com.kc.board.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Runnable
import android.os.SystemClock
import com.kc.board.shared.table.TableGame
import java.io.data
import java.io.toBytes
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreBluetooth.*
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.darwin.NSObject

/**
 * Bluetooth rooms, speaking what the Android app does: a guest writes with response to RX, the host notifies on TX, and
 * every frame has four bytes of length before it. Only the announcement differs: an iPhone may not advertise service data,
 * so its whole room record is the one service UUID it does advertise ([BleRoomRecord.toUuid]).
 * Everything runs on the main thread. CoreBluetooth does not hold on to its delegates, so they are kept here.
 */
internal class BleTransport(@Suppress("UNUSED_PARAMETER") context: Context, private val events: NearbyEvents) : RoomTransport {
    private val main = Handler(Looper.getMainLooper())
    private var closed = false
    private val directory = RoomDirectory<CBPeripheral>(events)

    // The guest's side.
    private var central: CBCentralManager? = null
    private val centralEvents = CentralEvents()
    private val peripheralEvents = PeripheralEvents()
    private var wantsScan = false
    private var scanning = false
    private var target: CBPeripheral? = null
    private var rx: CBCharacteristic? = null
    private var guest: Peer? = null

    // The host's side.
    private var station: CBPeripheralManager? = null
    private val stationEvents = StationEvents()
    private var announcement: String? = null
    private var service: CBMutableService? = null
    private var tx: CBMutableCharacteristic? = null
    private val clients = LinkedHashMap<String, Peer>()
    /** The system's outgoing queue is full; it says when there is room again. */
    private var blocked: Peer? = null

    private fun unavailable(state: CBManagerState): String? = when (state) {
        CBManagerStateUnauthorized -> "未获蓝牙权限，请在系统设置中允许弈叙使用蓝牙"
        CBManagerStatePoweredOff -> "请先打开蓝牙"
        CBManagerStateUnsupported -> "该设备不支持低功耗蓝牙"
        else -> null
    }

    // ---------------------------------------------------------------- finding

    private val expiry = object : Runnable {
        override fun run() {
            if (closed || !scanning) return
            directory.expire(SystemClock.elapsedRealtime() - 15_000)
            main.postDelayed(this, 5000)
        }
    }

    override fun discover() {
        wantsScan = true
        if (central == null) central = CBCentralManager(centralEvents, null, mapOf<Any?, Any?>(CBCentralManagerOptionShowPowerAlertKey to false))
        else scan()
    }

    private fun scan() {
        val manager = central ?: return
        if (closed || !wantsScan || scanning || manager.state != CBManagerStatePoweredOn) return
        scanning = true
        // No service filter: an iPhone's room record is itself the service it names. Repeats keep rooms fresh.
        manager.scanForPeripheralsWithServices(null, mapOf<Any?, Any?>(CBCentralManagerScanOptionAllowDuplicatesKey to true))
        main.postDelayed(expiry, 5000)
    }

    private fun stopScan() {
        wantsScan = false
        if (!scanning) return
        scanning = false
        main.removeCallbacks(expiry)
        central?.stopScan()
    }

    private fun seen(peripheral: CBPeripheral, advertisement: Map<Any?, *>, signal: Int) {
        val data = (advertisement[CBAdvertisementDataServiceDataKey] as? Map<*, *>)
            ?.entries?.firstOrNull { (it.key as? CBUUID) == SERVICE }?.value as? NSData
        val record = data?.let { BleRoomRecord.fromBytes(it.toBytes()) }
            ?: (advertisement[CBAdvertisementDataServiceUUIDsKey] as? List<*>)
                ?.firstNotNullOfOrNull { id -> (id as? CBUUID)?.let { BleRoomRecord.fromUuid(it.UUIDString) } }
            ?: return
        val game = TableGame.entries.getOrNull(record.game.toInt())
        val room = NearbyRoom(record.code, game?.roomTitle() ?: PartyMarker.TITLE, NearbyTransport.BLE, record.instance,
            signal = BleSignal.fromRssi(signal), party = record.party)
        directory.seen(peripheral.identifier.UUIDString, room, peripheral, SystemClock.elapsedRealtime())
    }

    private inner class CentralEvents : NSObject(), CBCentralManagerDelegateProtocol {
        override fun centralManagerDidUpdateState(central: CBCentralManager) {
            if (closed) return
            val problem = unavailable(central.state)
            if (problem == null) { scan(); return }
            // The system forgets scans and connections when Bluetooth goes off, without saying so.
            scanning = false
            main.removeCallbacks(expiry)
            val peer = guest
            if (peer != null && peer.subscribed) peer.close() else { abandon(); events.failure(problem) }
        }
        override fun centralManager(
            central: CBCentralManager, didDiscoverPeripheral: CBPeripheral, advertisementData: Map<Any?, *>, RSSI: NSNumber,
        ) { if (!closed && scanning) seen(didDiscoverPeripheral, advertisementData, RSSI.intValue) }
        override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
            if (!closed && didConnectPeripheral == target) didConnectPeripheral.discoverServices(listOf(SERVICE))
        }
        @ObjCSignatureOverride
        override fun centralManager(central: CBCentralManager, didFailToConnectPeripheral: CBPeripheral, error: NSError?) =
            lost(didFailToConnectPeripheral)
        @ObjCSignatureOverride
        override fun centralManager(central: CBCentralManager, didDisconnectPeripheral: CBPeripheral, error: NSError?) =
            lost(didDisconnectPeripheral)
        private fun lost(peripheral: CBPeripheral) {
            if (closed || peripheral != target) return
            if (guest?.subscribed == true) guest?.close() else failJoin("无法连接蓝牙房间，请靠近后重试")
        }
    }

    // ---------------------------------------------------------------- joining

    override fun connect(code: String, instance: String) {
        val peripheral = directory.endpoint(code, instance) ?: return events.failure("房间已变化或房间码冲突，请重新搜索")
        stopScan()
        val peer = Peer(null)
        target = peripheral; guest = peer
        peripheral.delegate = peripheralEvents
        central?.connectPeripheral(peripheral, null)
        // CoreBluetooth itself would keep trying for ever.
        main.postDelayed({ if (guest === peer && peer.active && !peer.subscribed) failJoin("连接蓝牙房间超时，请靠近后重试") }, 15_000)
    }

    private fun abandon() {
        guest?.active = false
        guest = null; rx = null
        target?.let { it.delegate = null; central?.cancelPeripheralConnection(it) }
        target = null
    }
    private fun failJoin(message: String) { abandon(); if (!closed) events.failure(message) }

    private fun pumpWrite(peer: Peer) {
        val peripheral = target ?: return
        val to = rx ?: return
        if (closed || peer.writing || !peer.hasData()) return
        // An Android host refuses a write split over several packets, so each one has to fit in a single packet.
        val bytes = peer.chunk(peripheral.maximumWriteValueLengthForType(CBCharacteristicWriteWithoutResponse).toInt())
        peer.writing = true
        peer.deadline()
        peripheral.writeValue(bytes.data(), to, CBCharacteristicWriteWithResponse)
    }

    private inner class PeripheralEvents : NSObject(), CBPeripheralDelegateProtocol {
        private fun current(peripheral: CBPeripheral) = !closed && peripheral == target
        override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
            if (!current(peripheral)) return
            val found = peripheral.services?.firstNotNullOfOrNull { s -> (s as? CBService)?.takeIf { it.UUID == SERVICE } }
            if (found == null) failJoin("对方没有兼容的蓝牙棋房服务") else peripheral.discoverCharacteristics(listOf(RX, TX), found)
        }
        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didDiscoverCharacteristicsForService: CBService, error: NSError?) {
            if (!current(peripheral)) return
            val found = didDiscoverCharacteristicsForService.characteristics.orEmpty().mapNotNull { it as? CBCharacteristic }
            val notifies = found.firstOrNull { it.UUID == TX }
            rx = found.firstOrNull { it.UUID == RX }
            if (notifies == null || rx == null) failJoin("对方没有兼容的蓝牙棋房服务") else peripheral.setNotifyValue(true, notifies)
        }
        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didUpdateNotificationStateForCharacteristic: CBCharacteristic, error: NSError?) {
            if (!current(peripheral) || didUpdateNotificationStateForCharacteristic.UUID != TX) return
            if (error == null && didUpdateNotificationStateForCharacteristic.isNotifying) guest?.activate()
            else if (guest?.subscribed == true) guest?.close() else failJoin("无法订阅房间状态")
        }
        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didUpdateValueForCharacteristic: CBCharacteristic, error: NSError?) {
            if (!current(peripheral) || error != null || didUpdateValueForCharacteristic.UUID != TX) return
            didUpdateValueForCharacteristic.value?.let { guest?.receive(it.toBytes()) }
        }
        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didWriteValueForCharacteristic: CBCharacteristic, error: NSError?) {
            if (!current(peripheral)) return
            val peer = guest ?: return
            // A host that cannot hang up on us refuses our writes instead.
            if (error != null) peer.close() else { peer.complete(); pumpWrite(peer) }
        }
        override fun peripheral(peripheral: CBPeripheral, didModifyServices: List<*>) {
            if (current(peripheral) && didModifyServices.any { (it as? CBService)?.UUID == SERVICE }) guest?.close()
        }
    }

    // ---------------------------------------------------------------- hosting

    override fun host(code: String, game: TableGame, instance: String, party: Boolean) {
        announcement = BleRoomRecord.toUuid(BleRoomRecord(if (party) PartyMarker.BLE else game.ordinal.toByte(), code, instance))
            ?: return events.failure("房间信息无效")
        station = CBPeripheralManager(stationEvents, null)
    }

    override fun retitle(code: String, game: TableGame, instance: String) {
        announcement = BleRoomRecord.toUuid(BleRoomRecord(game.ordinal.toByte(), code, instance)) ?: return
        station?.takeIf { it.isAdvertising() }?.apply { stopAdvertising(); advertise() }
    }

    private fun CBPeripheralManager.advertise() =
        startAdvertising(mapOf<Any?, Any?>(CBAdvertisementDataServiceUUIDsKey to listOf(CBUUID.UUIDWithString(checkNotNull(announcement)))))

    private fun openService() {
        val manager = station ?: return
        if (service != null) return
        val notify = CBMutableCharacteristic(TX, CBCharacteristicPropertyNotify, null, CBAttributePermissionsReadable)
        val write = CBMutableCharacteristic(RX, CBCharacteristicPropertyWrite, null, CBAttributePermissionsWriteable)
        val room = CBMutableService(SERVICE, true).apply { setCharacteristics(listOf(write, notify)) }
        tx = notify; service = room
        manager.addService(room)
    }

    private fun pumpNotifications() {
        val manager = station ?: return
        val from = tx ?: return
        while (!closed && blocked == null) {
            // Each guest in turn, so an avatar for one cannot hold up the room.
            val (id, peer) = clients.entries.firstOrNull { it.value.hasData() } ?: return
            clients.remove(id); clients[id] = peer
            val to = peer.remote ?: return
            if (manager.updateValue(peer.chunk(to.maximumUpdateValueLength.toInt()).data(), from, listOf(to))) peer.complete()
            else { blocked = peer; peer.writing = true; peer.deadline() }
        }
    }

    private inner class StationEvents : NSObject(), CBPeripheralManagerDelegateProtocol {
        override fun peripheralManagerDidUpdateState(peripheral: CBPeripheralManager) {
            if (closed) return
            if (peripheral.state == CBManagerStatePoweredOn) { openService(); return }
            val problem = unavailable(peripheral.state) ?: return
            service = null; tx = null
            clients.values.toList().forEach { it.close() }
            events.failure(problem)
        }
        override fun peripheralManager(peripheral: CBPeripheralManager, didAddService: CBService, error: NSError?) {
            if (closed) return
            if (error != null) events.failure("蓝牙服务注册失败（${error.code}）")
            else peripheral.advertise()
        }
        override fun peripheralManagerDidStartAdvertising(peripheral: CBPeripheralManager, error: NSError?) {
            if (!closed && error != null) events.failure("蓝牙房间广播失败（${error.code}）")
        }
        @ObjCSignatureOverride
        override fun peripheralManager(peripheral: CBPeripheralManager, central: CBCentral, didSubscribeToCharacteristic: CBCharacteristic) {
            if (closed || didSubscribeToCharacteristic.UUID != TX) return
            val id = central.identifier.UUIDString
            clients[id]?.close()
            // One guest too many gets no link: its first write is refused and it leaves.
            if (clients.size >= RoomAuthority.MAX_MEMBERS) return
            // Known before it is told to begin: the room's first words go out at once, and only to guests in the list.
            val peer = Peer(central)
            clients[id] = peer
            peer.activate()
        }
        @ObjCSignatureOverride
        override fun peripheralManager(peripheral: CBPeripheralManager, central: CBCentral, didUnsubscribeFromCharacteristic: CBCharacteristic) {
            if (!closed && didUnsubscribeFromCharacteristic.UUID == TX) clients[central.identifier.UUIDString]?.close()
        }
        override fun peripheralManager(peripheral: CBPeripheralManager, didReceiveWriteRequests: List<*>) {
            val requests = didReceiveWriteRequests.mapNotNull { it as? CBATTRequest }
            val first = requests.firstOrNull() ?: return
            val fine = !closed && requests.all {
                it.characteristic.UUID == RX && it.offset == 0uL && (it.value?.length ?: 0uL) in 1uL..512uL && it.central.identifier.UUIDString in clients
            }
            // The system wants exactly one answer for the lot, given to the first.
            peripheral.respondToRequest(first, if (fine) CBATTErrorSuccess else CBATTErrorRequestNotSupported)
            if (fine) for (request in requests) clients[request.central.identifier.UUIDString]?.receive(request.value!!.toBytes())
        }
        override fun peripheralManagerIsReadyToUpdateSubscribers(peripheral: CBPeripheralManager) {
            if (closed) return
            blocked?.ready()
            blocked = null
            pumpNotifications()
        }
    }

    // ---------------------------------------------------------------- one connection

    /** [remote] is the guest this phone hosts; null for this phone's own link to a host. */
    private inner class Peer(val remote: CBCentral?) : FlushingLink {
        private val hostSide get() = remote != null
        var active = true
        var subscribed = false
            private set
        var writing = false
        private val timer = Runnable { if (active && writing) close() }
        private val queue = ArrayDeque<ByteArray>()
        private var offset = 0
        private var inFlight = 0
        private var queued = 0
        private val early = ArrayDeque<ByteArray>()
        private var draining = false
        private val guard = if (hostSide) InboundGuard.forHost() else InboundGuard.forClient()
        private val input = FrameReader({ frame ->
            if (!draining && active) { if (guard.rate()) events.received(this, frame) else close() }
        }, if (hostSide) 16 * 1024 else RoomWire.MAX_FRAME)

        fun activate() {
            if (subscribed || !active) return
            subscribed = true
            events.opened(this)
            while (early.isNotEmpty() && active) receive(early.removeFirst())
        }
        fun receive(bytes: ByteArray) {
            if (!active) return
            if (!subscribed) {
                // The host may speak before the system has told us that we are subscribed.
                if (early.sumOf { it.size } + bytes.size <= 512) early.addLast(bytes) else failJoin("蓝牙房间数据异常")
                return
            }
            try { input.append(bytes) } catch (_: IllegalArgumentException) { close() }
        }
        fun hasData() = active && subscribed && queue.isNotEmpty()
        fun chunk(room: Int): ByteArray {
            val data = queue.first()
            val end = minOf(data.size, offset + room.coerceIn(20, 512))
            inFlight = end - offset
            return data.copyOfRange(offset, end)
        }
        /** What [chunk] gave is on its way. */
        fun complete() {
            ready()
            if (!active || queue.isEmpty()) return
            offset += inFlight; inFlight = 0
            if (offset == queue.first().size) { queued -= queue.removeFirst().size; offset = 0 }
            if (draining && queue.isEmpty()) close()
        }
        fun ready() { writing = false; main.removeCallbacks(timer) }
        fun deadline() { main.removeCallbacks(timer); main.postDelayed(timer, 12_000) }

        override fun send(bytes: ByteArray) {
            if (!active || draining) return
            if (queue.size >= 128 || queued + bytes.size > 1024 * 1024) { close(); return }
            val data = framed(bytes)
            queued += data.size
            queue.addLast(data)
            if (hostSide) pumpNotifications() else pumpWrite(this)
        }
        override fun closeAfterFlush() {
            if (!active || draining) return
            if (queue.isEmpty()) { close(); return }
            draining = true
            main.postDelayed({ close() }, 3000)
        }
        override fun close() {
            if (!active) return
            active = false
            ready(); queue.clear(); early.clear()
            if (remote != null) {
                // An iPhone host cannot hang up; without a link here the guest's next write is refused and it leaves.
                val id = remote.identifier.UUIDString
                if (clients[id] === this) clients.remove(id)
                if (blocked === this) blocked = null
            } else if (guest === this) abandon()
            if (closed) return
            events.closed(this)
            if (hostSide) pumpNotifications()
        }
    }

    // ---------------------------------------------------------------- ending

    override fun close() {
        if (closed) return
        closed = true
        stopScan()
        clients.values.toList().forEach { it.close() }
        guest?.close()
        abandon()
        central?.delegate = null
        central = null
        station?.apply { delegate = null; stopAdvertising(); removeAllServices() }
        station = null; service = null; tx = null
    }

    private companion object {
        val SERVICE = CBUUID.UUIDWithString("643cc498-b612-4cd5-8465-2a759621a1f0")
        val RX = CBUUID.UUIDWithString("643cc499-b612-4cd5-8465-2a759621a1f0")
        val TX = CBUUID.UUIDWithString("643cc49a-b612-4cd5-8465-2a759621a1f0")
    }
}
