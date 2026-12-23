// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** The QR modules of a payload (no quiet zone). Every renderer draws this same matrix. */
class QrMatrix private constructor(val size: Int, private val bits: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = bits[y * size + x]

    companion object {
        const val QUIET = 4

        fun encode(payload: String): QrMatrix {
            val m = QrFalseFinder.encode(payload, ErrorCorrectionLevel.M, utf8 = true, cache = false)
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
