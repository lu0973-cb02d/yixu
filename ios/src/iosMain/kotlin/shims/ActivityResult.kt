@file:Suppress("PackageDirectoryMismatch")
package androidx.activity.compose

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.kc.board.ui.topController
import java.io.File
import java.io.toBytes
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerConfigurationAssetRepresentationModeCurrent
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Android's document picker, answered by the iPhone's photo picker, which needs no permission to the photo library. */
@Composable
fun rememberLauncherForActivityResult(@Suppress("UNUSED_PARAMETER") contract: ActivityResultContracts.OpenDocument, onResult: (Uri?) -> Unit): PicturePicker {
    val latest by rememberUpdatedState(onResult)
    return remember { PicturePicker { latest(it) } }
}

class PicturePicker internal constructor(private val done: (Uri?) -> Unit) {
    /** The picker does not hold on to its delegate. */
    private var listener: Listener? = null

    fun launch(@Suppress("UNUSED_PARAMETER") types: Array<String>) {
        val top = topController() ?: return done(null)
        val picker = PHPickerViewController(PHPickerConfiguration().apply {
            filter = PHPickerFilter.imagesFilter; selectionLimit = 1
            // The picture as it is: otherwise the system converts a HEIC one first, which may fail, and UIImage reads those itself.
            preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCurrent
        })
        listener = Listener().also { picker.delegate = it }
        top.presentViewController(picker, true, null)
    }

    private inner class Listener : NSObject(), PHPickerViewControllerDelegateProtocol {
        override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
            picker.dismissViewControllerAnimated(true, null)
            listener = null
            val item = (didFinishPicking.firstOrNull() as? PHPickerResult)?.itemProvider ?: return done(null)
            item.loadDataRepresentationForTypeIdentifier("public.image") { data, fault ->
                if (data == null) com.kc.board.tell("YIXU PICTURE not handed over: " + (fault?.localizedDescription ?: "no reason given"))
                val file = data?.let { d ->
                    runCatching { File(NSTemporaryDirectory() + NSUUID().UUIDString + ".image").also { it.writeBytes(d.toBytes()) } }.getOrNull()
                }
                // An address that leads nowhere makes the screen say the picture cannot be read.
                dispatch_async(dispatch_get_main_queue()) { done(file?.let(Uri::fromFile) ?: Uri.parse("")) }
            }
        }
    }
}
