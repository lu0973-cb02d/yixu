@file:Suppress("PackageDirectoryMismatch")
package okio

class ByteString private constructor(private val data: ByteArray) {
    fun toByteArray() = data.copyOf()
    companion object { fun ByteArray.toByteString() = ByteString(copyOf()) }
}
