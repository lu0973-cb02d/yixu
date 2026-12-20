package com.kc.board.net

/** Reassembles a stream of length-prefixed payloads across arbitrary ATT packet boundaries. */
internal class FrameReader(private val frame: (ByteArray) -> Unit, private val limit: Int = RoomWire.MAX_FRAME) {
    private val header = ByteArray(4)
    private var headerSize = 0
    private var payload: ByteArray? = null
    private var offset = 0

    fun append(bytes: ByteArray) {
        var at = 0
        while (at < bytes.size) {
            val target = payload
            if (target == null) {
                val n = minOf(header.size - headerSize, bytes.size - at)
                bytes.copyInto(header, headerSize, at, at + n); at += n; headerSize += n
                if (headerSize == header.size) {
                    val size = WireReader(header).readInt()
                    require(size in 4..limit)
                    payload = ByteArray(size); headerSize = 0; offset = 0
                }
            } else {
                val n = minOf(target.size - offset, bytes.size - at)
                bytes.copyInto(target, offset, at, at + n); at += n; offset += n
                if (offset == target.size) {
                    payload = null; frame(target)
                }
            }
        }
    }
}

internal fun framed(bytes: ByteArray): ByteArray = WireWriter().apply { writeInt(bytes.size); write(bytes) }.toByteArray()
