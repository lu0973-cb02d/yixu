package com.kc.board.ui

import com.kc.board.shared.qr.QrCode
import platform.CoreImage.CIDetector
import platform.CoreImage.CIDetectorAccuracy
import platform.CoreImage.CIDetectorAccuracyHigh
import platform.CoreImage.CIDetectorTypeQRCode
import platform.CoreImage.CIImage
import platform.CoreImage.CIQRCodeFeature
import platform.Foundation.NSURL

/** The invitation as dark and light squares, four light ones around it. */
internal class QrGrid(private val code: QrCode) {
    val width = code.size + 8
    val height get() = width
    fun get(x: Int, y: Int) = x - 4 in 0 until code.size && y - 4 in 0 until code.size && code.dark(x - 4, y - 4)
}

internal fun RoomQrCodec.grid(invite: RoomInvite) = QrGrid(QrCode.encode(invite.link))

/** The first room invitation among the QR codes in a picture file. */
internal fun RoomQrCodec.readPicture(path: String): RoomInvite? {
    val picture = CIImage.imageWithContentsOfURL(NSURL.fileURLWithPath(path)) ?: return null
    val detector = CIDetector.detectorOfType(CIDetectorTypeQRCode, null, mapOf<Any?, Any?>(CIDetectorAccuracy to CIDetectorAccuracyHigh)) ?: return null
    return detector.featuresInImage(picture).firstNotNullOfOrNull { (it as? CIQRCodeFeature)?.messageString?.let(::invitation) }
}
