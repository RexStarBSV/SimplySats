// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

/**
 * What the camera is asked for when scanning, chosen by the largest code the screen can receive. Measured 2026-12-20 on two
 * phones: 640x480 read codes up to about 300 bytes (QR version about 16) every time, failed some at 500 bytes and most from 800
 * up; an old phone analyses about ten times as many pictures a second at 640x480. A screen that can receive a code from an
 * unbounded producer (an external wallet, a payment link, a raw text path) can show a code up to about 2900 bytes (version 40),
 * and 1280x720 was proven only to about 1200 bytes, so it gets 1920x1080.
 */
object QrScanProfile {
    class Size(val width: Int, val height: Int)

    /** The largest code (its text, in bytes) that is read at the small size, with the measured margin. */
    const val SMALL_CODE_MAX_BYTES = 300

    /** From this size up, 1280x720 is not proven (it was proven to about 1200 bytes). */
    const val DENSE_CODE_MIN_BYTES = 1000

    val SMALL = Size(640, 480)
    val SINGLE = Size(1280, 720)
    val DENSE = Size(1920, 1080)

    /** The largest valid code of each screen whose input has a fixed shape (anything the screen would refuse is not counted). */
    const val XPUB_CODE_BYTES = 112           // a base58 extended public key is 111 characters
    const val SWEEP_KEY_CODE_BYTES = 58       // a WIF key is 51 or 52 characters, a BIP 38 key 58

    /** [largestCodeBytes] is null when the producer is unbounded. */
    fun analysisSize(largestCodeBytes: Int?): Size = when {
        largestCodeBytes == null -> DENSE
        largestCodeBytes <= SMALL_CODE_MAX_BYTES -> SMALL
        largestCodeBytes >= DENSE_CODE_MIN_BYTES -> DENSE
        else -> SINGLE
    }

    /** A steady 30 fps auto-exposure target is asked for only on a camera that lists exactly (30, 30). */
    fun steadyFpsListed(ranges: List<Pair<Int, Int>>): Boolean = ranges.any { it.first == 30 && it.second == 30 }
}
