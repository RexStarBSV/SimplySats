// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/** The one ZXing reading recipe of the scanner and of the display self-check, so the two cannot drift apart. */
object QrReading {
    fun newReader(): MultiFormatReader =
        MultiFormatReader().apply {
            setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
        }

    /** The whole picture, then its middle half, each with the local binarizer and then the global one. */
    fun read(reader: MultiFormatReader, source: LuminanceSource): String? {
        val w = source.width
        val h = source.height
        val side = minOf(w, h) / 2
        val crops = listOf(intArrayOf(0, 0, w, h), intArrayOf((w - side) / 2, (h - side) / 2, side, side))
        for (c in crops) {
            val part = if (c[2] == w && c[3] == h) source else source.crop(c[0], c[1], c[2], c[3])
            for (bitmap in listOf(BinaryBitmap(HybridBinarizer(part)), BinaryBitmap(GlobalHistogramBinarizer(part)))) {
                try {
                    return reader.decodeWithState(bitmap).text
                } catch (e: ReaderException) {
                } finally {
                    reader.reset()
                }
            }
        }
        return null
    }

    /**
     * [read], and only when every attempt missed, the same attempts on the picture turned 90 degrees. A data area that
     * looks like a finder pattern can be confirmed before the real corner in one scan direction and not in the other.
     */
    fun readWithRetry(reader: MultiFormatReader, source: LuminanceSource, buffer: ByteArray? = null): String? =
        read(reader, source) ?: read(reader, rotated(source, buffer))

    /** The picture turned a quarter turn clockwise, into [buffer] when it is big enough (the caller zeroes it). */
    fun rotated(source: LuminanceSource, buffer: ByteArray? = null): LuminanceSource {
        val w = source.width
        val h = source.height
        val from = source.matrix
        val to = if (buffer != null && buffer.size >= w * h) buffer else ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) to[x * h + (h - 1 - y)] = from[y * w + x]
        return PlanarYUVLuminanceSource(to, h, w, 0, 0, h, w, false)
    }
}
