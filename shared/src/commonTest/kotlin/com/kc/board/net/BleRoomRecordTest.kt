package com.kc.board.net

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BleRoomRecordTest {
    private val record = BleRoomRecord(PartyMarker.BLE, "1234", "001122aabbccdd")

    @Test fun bytesRoundTrip() {
        val bytes = checkNotNull(BleRoomRecord.toBytes(record))
        assertEquals(13, bytes.size)
        assertEquals(record, BleRoomRecord.fromBytes(bytes))
        assertContentEquals(bytes, checkNotNull(BleRoomRecord.toBytes(checkNotNull(BleRoomRecord.fromBytes(bytes)))))
    }

    @Test fun uuidRoundTrip() {
        val uuid = checkNotNull(BleRoomRecord.toUuid(record))
        assertEquals("4b423203-6431-3233-3400-1122aabbccdd", uuid)
        assertEquals(record, BleRoomRecord.fromUuid(uuid))
    }

    @Test fun rejectsMalformed() {
        assertNull(BleRoomRecord.fromBytes(ByteArray(12)))
        assertNull(BleRoomRecord.fromUuid("4b4232"))
        assertNull(BleRoomRecord.toBytes(record.copy(code = "12x4")))
    }
}
