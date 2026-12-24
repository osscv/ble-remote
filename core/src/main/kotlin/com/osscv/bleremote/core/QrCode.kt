package com.osscv.bleremote.core

import com.google.zxing.WriterException
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

object QrCode {
    /** The cells of a QR code, true = dark, without a margin; null if [text] is too long. */
    fun encode(text: String): Array<BooleanArray>? = try {
        val matrix = Encoder.encode(text, ErrorCorrectionLevel.M).matrix
        Array(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix.get(x, y).toInt() == 1 } }
    } catch (_: WriterException) {
        null
    }
}
