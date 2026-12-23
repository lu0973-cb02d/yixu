package com.kc.board.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.readValue
import platform.AVFoundation.*
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceOrientationDidChangeNotification
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UIView
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/** The camera picture, reading QR codes until one is a room invitation. */
@Composable
internal fun LiveRoomScanner(modifier: Modifier, onCode: (RoomInvite) -> Unit, onInvalid: () -> Unit, onError: () -> Unit) {
    val latestFound by rememberUpdatedState(onCode)
    val latestInvalid by rememberUpdatedState(onInvalid)
    val latestFailure by rememberUpdatedState(onError)
    val camera = remember { ScanCamera({ latestFound(it) }, { latestInvalid() }, { latestFailure() }) }
    UIKitView(factory = { camera.start(); camera.view }, modifier = modifier, onRelease = { camera.stop() })
}

private class ScanCamera(val found: (RoomInvite) -> Unit, val invalid: () -> Unit, val failure: () -> Unit) :
    NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
    private val session = AVCaptureSession()
    val view = CameraView(AVCaptureVideoPreviewLayer(session = session).apply { videoGravity = AVLayerVideoGravityResizeAspectFill })
    private var done = false
    private var reported = false

    fun start() {
        val device = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo)
        val input = device?.let { AVCaptureDeviceInput.deviceInputWithDevice(it, null) }
        val output = AVCaptureMetadataOutput()
        if (input == null || !session.canAddInput(input) || !session.canAddOutput(output)) {
            dispatch_async(dispatch_get_main_queue()) { if (!done) failure() }
            return
        }
        session.addInput(input); session.addOutput(output)
        output.setMetadataObjectsDelegate(this, dispatch_get_main_queue())
        output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        // Starting and stopping take a while and would hold the screen up.
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) { session.startRunning() }
    }

    fun stop() {
        done = true
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) { session.stopRunning() }
    }

    override fun captureOutput(output: AVCaptureOutput, didOutputMetadataObjects: List<*>, fromConnection: AVCaptureConnection) {
        if (done) return
        val text = didOutputMetadataObjects.firstNotNullOfOrNull { (it as? AVMetadataMachineReadableCodeObject)?.stringValue } ?: return
        val invite = RoomQrCodec.invitation(text)
        if (invite != null) { done = true; found(invite) } else if (!reported) { reported = true; invalid() }
    }
}

private class CameraView(private val picture: AVCaptureVideoPreviewLayer) : UIView(frame = CGRectZero.readValue()) {
    private var turns: NSObjectProtocol? = null

    init { layer.addSublayer(picture) }
    override fun layoutSubviews() { super.layoutSubviews(); picture.setFrame(bounds); turn() }

    override fun didMoveToWindow() {
        super.didMoveToWindow(); turn()
        turns?.let { NSNotificationCenter.defaultCenter.removeObserver(it); UIDevice.currentDevice.endGeneratingDeviceOrientationNotifications() }
        turns = null
        if (window == null) return
        // From one side straight over to the other the size stays the same, so nothing is laid out again.
        UIDevice.currentDevice.beginGeneratingDeviceOrientationNotifications()
        turns = NSNotificationCenter.defaultCenter.addObserverForName(UIDeviceOrientationDidChangeNotification, null, NSOperationQueue.mainQueue) {
            // The screen turns a moment after the phone.
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 500_000_000L), dispatch_get_main_queue()) { turn() }
        }
    }

    /** The camera picture does not turn with the screen by itself. */
    private fun turn() {
        val connection = picture.connection ?: return
        if (!connection.supportsVideoOrientation) return
        connection.videoOrientation = when (window?.windowScene?.interfaceOrientation) {
            UIInterfaceOrientationLandscapeLeft -> AVCaptureVideoOrientationLandscapeLeft
            UIInterfaceOrientationLandscapeRight -> AVCaptureVideoOrientationLandscapeRight
            UIInterfaceOrientationPortraitUpsideDown -> AVCaptureVideoOrientationPortraitUpsideDown
            else -> AVCaptureVideoOrientationPortrait
        }
    }
}
