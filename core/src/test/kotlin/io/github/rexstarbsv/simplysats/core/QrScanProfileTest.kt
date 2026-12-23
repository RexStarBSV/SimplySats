// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.print.QrScanProfile
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QrScanProfileTest {
    private fun size(bytes: Int?) = QrScanProfile.analysisSize(bytes).let { it.width to it.height }

    private fun longest(chunk: Int, frames: Int) =
        AnimatedQr.frames(ByteArray(chunk * frames) { (it * 31).toByte() }, chunk).maxOf { it.toByteArray().size }

    @Test
    fun a_screen_gets_640x480_only_when_its_largest_code_is_at_or_below_300_bytes() {
        assertEquals(300, QrScanProfile.SMALL_CODE_MAX_BYTES)
        assertEquals(640 to 480, size(1))
        assertEquals(640 to 480, size(300))
        assertEquals(1280 to 720, size(301))
        assertEquals(1280 to 720, size(999))
        assertEquals(1920 to 1080, size(1000))
        assertEquals(1920 to 1080, size(2900))
    }

    @Test
    fun an_unbounded_producer_gets_1920x1080() {
        assertEquals(1920 to 1080, size(null))
    }

    @Test
    fun the_fixed_shape_screens_are_small() {
        for (b in listOf(QrScanProfile.XPUB_CODE_BYTES, QrScanProfile.SWEEP_KEY_CODE_BYTES)) assertEquals(640 to 480, size(b))
        assertTrue(("xpub" + "1".repeat(107)).length <= QrScanProfile.XPUB_CODE_BYTES)
        assertTrue("6PRVWUbkzzsbcVac2qwfssoUJAN1Xhrg6bNk8J7Nzm5H7kxEbn2Nh2ZoGg".length <= QrScanProfile.SWEEP_KEY_CODE_BYTES)
        assertTrue("KwDiBf89QgGbjEhKnhXJuH7LrciVrZi3qYjgd9M7rFU73sVHnoWn".length <= QrScanProfile.SWEEP_KEY_CODE_BYTES)
    }

    @Test
    fun the_exact_frame_text_length_at_160_and_200_byte_chunks() {
        assertEquals(245, longest(160, 20))
        assertEquals(297, longest(200, 20))
        assertTrue(longest(200, 399) <= QrScanProfile.SMALL_CODE_MAX_BYTES)
    }

    @Test
    fun a_shown_frame_at_this_apps_chunk_is_under_300_bytes() {
        assertEquals(160, AnimatedQr.DEFAULT_CHUNK)
        assertEquals(245, longest(AnimatedQr.DEFAULT_CHUNK, 20))
        assertTrue(longest(AnimatedQr.DEFAULT_CHUNK, AnimatedQr.MAX_FRAMES - 1) <= QrScanProfile.SMALL_CODE_MAX_BYTES)
    }

    @Test
    fun the_steady_rate_needs_exactly_30_to_30_listed() {
        assertTrue(QrScanProfile.steadyFpsListed(listOf(15 to 30, 30 to 30, 60 to 60)))
        assertFalse(QrScanProfile.steadyFpsListed(listOf(15 to 30, 24 to 30, 30 to 60)))
        assertFalse(QrScanProfile.steadyFpsListed(emptyList()))
    }
}
