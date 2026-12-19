@file:Suppress("PackageDirectoryMismatch")
package android.net

import java.io.File

/** Where a chosen picture is; always a file of this app's own. */
class Uri private constructor(private val file: String) {
    override fun toString() = file
    companion object {
        fun parse(text: String) = Uri(text)
        fun fromFile(file: File) = Uri(file.path)
    }
}
