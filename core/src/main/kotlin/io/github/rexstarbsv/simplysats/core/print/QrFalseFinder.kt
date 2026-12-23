// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * About 2 percent of QR frames carry a look-alike of a finder pattern in the data area, and the ZXing detector then
 * never finds the code (a camera sees the same frame the same way every time). The encoded matrix is checked with the
 * scanner's own recipe, strictly (no rotated retry), and when it fails the other eight masks are tried in order. Version,
 * error correction, quiet zone and the text are untouched; the mask is not part of any wire format.
 */
object QrFalseFinder {
    private const val PX = 4
    private const val QUIET = 4
    private const val CACHE_MAX = 512

    private val cache = object : LinkedHashMap<String, BitMatrix>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BitMatrix>?) = size > CACHE_MAX
    }

    /** The module matrix (no quiet zone) of [text] at [ecl] (the writer default when null), safe to read by ZXing. */
    fun encode(text: String, ecl: ErrorCorrectionLevel? = null, utf8: Boolean = false, cache: Boolean = true): BitMatrix {
        if (!cache) return make(text, ecl, utf8)
        val key = key(text, ecl, utf8)
        val gen = synchronized(this.cache) { this.cache[key]?.let { return it.clone() }; generation }
        val made = make(text, ecl, utf8)
        synchronized(this.cache) { if (generation == gen) this.cache[key] = made }
        return made.clone()
    }

    private fun key(text: String, ecl: ErrorCorrectionLevel?, utf8: Boolean) = "${ecl ?: "-"}|$utf8|$text"

    internal fun contains(text: String, ecl: ErrorCorrectionLevel? = null, utf8: Boolean = false): Boolean =
        synchronized(cache) { cache.containsKey(key(text, ecl, utf8)) }

    /** Drops every cached matrix; a print job ending, the app locking and a wallet erase call this, so no shown address or key text outlives them. */
    fun clear() = synchronized(cache) { cache.clear(); generation++ }

    /** Bumped by [clear]: an encode that began before a clear does not put its result back. */
    private var generation = 0

    private fun hints(ecl: ErrorCorrectionLevel?, utf8: Boolean, mask: Int?): Map<EncodeHintType, Any> {
        val h = HashMap<EncodeHintType, Any>()
        h[EncodeHintType.MARGIN] = 0
        if (ecl != null) h[EncodeHintType.ERROR_CORRECTION] = ecl
        if (utf8) h[EncodeHintType.CHARACTER_SET] = "UTF-8"
        if (mask != null) h[EncodeHintType.QR_MASK_PATTERN] = mask
        return h
    }

    private fun make(text: String, ecl: ErrorCorrectionLevel?, utf8: Boolean): BitMatrix {
        val auto = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints(ecl, utf8, null))
        if (reads(auto, text)) return auto
        for (mask in 0..7) {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints(ecl, utf8, mask))
            if (reads(m, text)) return m
        }
        System.err.println("QrFalseFinder: no mask reads back; keeping the automatic one")
        return auto
    }

    /** Whether the scanner's recipe, without the rotated retry, reads [m] drawn at 4 px a module with a 4-module quiet zone. */
    fun reads(m: BitMatrix, text: String): Boolean = QrReading.read(QrReading.newReader(), picture(m)) == text

    /** [m] drawn at 4 px a module with a 4-module quiet zone, as a camera-sized luminance picture. */
    fun picture(m: BitMatrix): PlanarYUVLuminanceSource {
        val side = (m.width + 2 * QUIET) * PX
        val lum = ByteArray(side * side) { -1 }
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) {
            for (dy in 0 until PX) for (dx in 0 until PX) lum[((y + QUIET) * PX + dy) * side + (x + QUIET) * PX + dx] = 0
        }
        return PlanarYUVLuminanceSource(lum, side, side, 0, 0, side, side, false)
    }

    /** Checks the frames ahead (an animated code), so the first showing of each costs nothing. */
    fun warm(frames: List<String>, ecl: ErrorCorrectionLevel? = null, utf8: Boolean = false, keepGoing: () -> Boolean = { true }) {
        for (f in frames) { if (!keepGoing()) return; encode(f, ecl, utf8) }
    }
}
