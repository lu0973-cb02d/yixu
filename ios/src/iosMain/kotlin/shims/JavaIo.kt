@file:Suppress("PackageDirectoryMismatch")
package java.io

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

open class IOException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)
open class InterruptedIOException(message: String? = null) : IOException(message)

internal fun NSData.toBytes(): ByteArray {
    val out = ByteArray(length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

internal fun ByteArray.data(): NSData = memScoped { NSData.create(bytes = allocArrayOf(this@data), length = size.toULong()) }

/** A file in the app's own folder. */
class File(val path: String) {
    constructor(parent: File, child: String) : this(parent.path.trimEnd('/') + "/" + child)
    private val manager get() = NSFileManager.defaultManager
    val name get() = path.substringAfterLast('/')
    val parentFile: File? get() = path.substringBeforeLast('/', "").ifEmpty { null }?.let(::File)
    val isFile: Boolean get() = exists()
    fun exists() = manager.fileExistsAtPath(path)
    fun delete() = exists() && manager.removeItemAtPath(path, null)
    fun mkdirs() = manager.createDirectoryAtPath(path, true, null, null)
    fun list(): Array<String>? = manager.contentsOfDirectoryAtPath(path, null)?.map { it.toString() }?.toTypedArray()
    fun readBytes(): ByteArray = NSData.dataWithContentsOfFile(path)?.toBytes() ?: throw IOException("cannot read $name")
    fun writeBytes(bytes: ByteArray) { if (!bytes.data().writeToFile(path, true)) throw IOException("cannot write $name") }
}
