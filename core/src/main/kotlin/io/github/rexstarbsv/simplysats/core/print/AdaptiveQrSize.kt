// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

/**
 * The camera size of a scan screen that takes both small animated frames and raw codes of any size: it starts at the small
 * size and, if no QR at all has decoded within [ESCALATE_AFTER_MS] of the first analysed frame, goes to the large one for
 * the rest of the scan. One way only: anything decoded at the small size keeps it, and a scan never steps back down. A new
 * scan makes a new instance. Pure: the camera screen feeds it frame times and decodes, and rebinds only when [onFrame] changes.
 */
class AdaptiveQrSize {
    private var firstFrameMs: Long? = null
    private var decodedAny = false
    var size: QrScanProfile.Size = START
        private set

    /** A frame was analysed at [nowMs]; returns the size the scan should be at now. */
    fun onFrame(nowMs: Long): QrScanProfile.Size {
        val first = firstFrameMs ?: nowMs.also { firstFrameMs = it }
        if (size === START && !decodedAny && nowMs - first >= ESCALATE_AFTER_MS) size = ESCALATED
        return size
    }

    /** Some QR decoded (whether or not the screen takes it). */
    fun onDecode() { decodedAny = true }

    companion object {
        const val ESCALATE_AFTER_MS = 3000L
        val START: QrScanProfile.Size = QrScanProfile.analysisSize(QrScanProfile.SMALL_CODE_MAX_BYTES)
        val ESCALATED: QrScanProfile.Size = QrScanProfile.analysisSize(null)
    }
}
