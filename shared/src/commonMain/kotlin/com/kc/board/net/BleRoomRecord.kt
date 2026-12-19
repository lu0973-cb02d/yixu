package com.kc.board.net

import com.kc.board.shared.table.TableGame

/** The thirteen bytes used to identify a BLE room in either advertisement format. */
data class BleRoomRecord(val game: Byte, val code: String, val instance: String) {
    val party: Boolean get() = game == PartyMarker.BLE

    companion object {
        private val prefix = byteArrayOf(0x4b, 0x42, 0x32)

        fun fromBytes(bytes: ByteArray): BleRoomRecord? {
            if (bytes.size != 13 || bytes[0].toInt() != RoomWire.VERSION) return null
            val code = bytes.copyOfRange(2, 6).decodeToString()
            if (!code.matches(Regex("[0-9]{4}"))) return null
            val instance = bytes.copyOfRange(6, 13).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            if (!instance.matches(Regex("[a-f0-9]{14}"))) return null
            val game = bytes[1]
            if (TableGame.entries.getOrNull(game.toInt()) == null && game != PartyMarker.BLE) return null
            return BleRoomRecord(game, code, instance)
        }

        fun toBytes(record: BleRoomRecord): ByteArray? {
            if (!record.code.matches(Regex("[0-9]{4}")) || !record.instance.matches(Regex("[a-f0-9]{14}"))) return null
            if (TableGame.entries.getOrNull(record.game.toInt()) == null && record.game != PartyMarker.BLE) return null
            return byteArrayOf(RoomWire.VERSION.toByte(), record.game) + record.code.encodeToByteArray() +
                record.instance.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }

        fun fromUuid(text: String): BleRoomRecord? {
            val hex = text.replace("-", "").lowercase()
            if (hex.length != 32 || !hex.startsWith("4b4232") || hex.any { it !in "0123456789abcdef" }) return null
            val bytes = ByteArray(13) { hex.substring(6 + it * 2, 8 + it * 2).toInt(16).toByte() }
            return fromBytes(bytes)
        }

        fun toUuid(record: BleRoomRecord): String? {
            val data = toBytes(record) ?: return null
            val hex = (prefix + data).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
        }
    }
}
