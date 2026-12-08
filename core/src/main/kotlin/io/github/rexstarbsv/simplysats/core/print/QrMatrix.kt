// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** The QR modules of a payload (no quiet zone). Every renderer draws this same matrix. */
class QrMatrix private constructor(val size: Int, private val bits: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = bits[y * size + x]

    companion object {
        const val QUIET = 4

        fun encode(payload: String): QrMatrix {
            val hints = mapOf(
                EncodeHintType.MARGIN to 0,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val m = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0, hints)
            return QrMatrix(m.width, BooleanArray(m.width * m.height) { m[it % m.width, it / m.width] })
        }
    }

    /** Pixels (black or white, ARGB) of the matrix with its quiet zone, [scale] pixels per module. */
    fun pixels(scale: Int): Pair<Int, IntArray> {
        val side = (size + 2 * QUIET) * scale
        val out = IntArray(side * side) { -1 }
        for (y in 0 until size) for (x in 0 until size) if (this[x, y]) {
            for (dy in 0 until scale) for (dx in 0 until scale) {
                out[((y + QUIET) * scale + dy) * side + (x + QUIET) * scale + dx] = 0xFF000000.toInt()
            }
        }
        return side to out
    }
}
