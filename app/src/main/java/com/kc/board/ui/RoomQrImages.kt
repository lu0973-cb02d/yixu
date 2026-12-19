package com.kc.board.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

// Drawing and reading the QR pictures themselves; ios/ does the same with its own tools.

internal fun RoomQrCodec.grid(code: String): BitMatrix = grid(RoomInvite(code))

internal fun RoomQrCodec.grid(invite: RoomInvite): BitMatrix = QRCodeWriter().encode(
    invite.link, BarcodeFormat.QR_CODE, 0, 0,
    mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4),
)

internal fun RoomQrCodec.read(source: LuminanceSource): String? = readInvitation(source)?.code

internal fun RoomQrCodec.readInvitation(source: LuminanceSource): RoomInvite? = readPayload(source)?.let(::invitation)

internal fun RoomQrCodec.readPayload(source: LuminanceSource): String? {
    val reader = QRCodeReader()
    for (input in listOf(source, source.invert())) {
        try {
            val result = reader.decode(BinaryBitmap(HybridBinarizer(input)), mapOf(DecodeHintType.TRY_HARDER to true))
            return result.text
        } catch (_: ReaderException) {
            reader.reset()
        }
    }
    return null
}
