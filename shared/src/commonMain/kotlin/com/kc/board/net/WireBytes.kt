package com.kc.board.net

/** Big-endian writer with the same layout as java.io.DataOutputStream for the calls the room wire makes. */
class WireWriter {
    private var data = ByteArray(64)
    var size = 0
        private set

    private fun room(n: Int) {
        if (size + n <= data.size) return
        var capacity = data.size * 2
        while (capacity < size + n) capacity *= 2
        data = data.copyOf(capacity)
    }

    fun writeByte(v: Int) { room(1); data[size++] = v.toByte() }
    fun writeBoolean(v: Boolean) = writeByte(if (v) 1 else 0)
    fun writeShort(v: Int) { writeByte(v shr 8); writeByte(v) }
    fun writeInt(v: Int) { writeByte(v ushr 24); writeByte(v ushr 16); writeByte(v ushr 8); writeByte(v) }
    fun write(bytes: ByteArray) { room(bytes.size); bytes.copyInto(data, size); size += bytes.size }
    fun toByteArray(): ByteArray = data.copyOf(size)
}

/** Big-endian reader matching java.io.DataInputStream; running past the end throws. */
class WireReader(private val data: ByteArray) {
    private var at = 0
    val available: Int get() = data.size - at

    private fun next(): Int {
        if (at >= data.size) throw IllegalArgumentException("frame ended early")
        return data[at++].toInt() and 255
    }

    fun readUnsignedByte(): Int = next()
    fun readByte(): Byte = next().toByte()
    fun readBoolean(): Boolean = next() != 0
    fun readUnsignedShort(): Int = (next() shl 8) or next()
    fun readInt(): Int = (next() shl 24) or (next() shl 16) or (next() shl 8) or next()
    fun readFully(n: Int): ByteArray {
        require(n in 0..available)
        return data.copyOfRange(at, at + n).also { at += n }
    }
}
