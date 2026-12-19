package com.kc.board.net

import android.content.Context
import com.kc.board.shared.table.TableGame

/** Bluetooth rooms. Being written; until then it says so. */
internal class BleTransport(@Suppress("UNUSED_PARAMETER") context: Context, private val events: NearbyEvents) : RoomTransport {
    override fun discover() = events.failure("蓝牙联机还在开发")
    override fun host(code: String, game: TableGame, instance: String, party: Boolean) = events.failure("蓝牙联机还在开发")
    override fun connect(code: String, instance: String) = events.failure("蓝牙联机还在开发")
    override fun close() {}
}
