// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.print.AdaptiveQrSize
import io.github.rexstarbsv.simplysats.core.print.QrScanProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class AdaptiveQrSizeTest {
    private val small = QrScanProfile.SMALL
    private val large = QrScanProfile.DENSE

    @Test
    fun it_starts_small_and_the_threshold_is_3_seconds() {
        assertEquals(3000L, AdaptiveQrSize.ESCALATE_AFTER_MS)
        assertSame(small, AdaptiveQrSize.START)
        assertSame(large, AdaptiveQrSize.ESCALATED)
        val a = AdaptiveQrSize()
        assertSame(small, a.onFrame(10_000))
        assertSame(small, a.onFrame(12_999))
    }

    @Test
    fun with_nothing_decoded_it_escalates_at_3_seconds_and_stays() {
        val a = AdaptiveQrSize()
        a.onFrame(10_000)
        assertSame(large, a.onFrame(13_000))
        a.onDecode()
        assertSame(large, a.onFrame(14_000))
        assertSame(large, a.size)
    }

    @Test
    fun a_decode_at_the_small_size_keeps_it_for_good() {
        val a = AdaptiveQrSize()
        a.onFrame(0)
        a.onDecode()
        assertSame(small, a.onFrame(60_000))
    }

    @Test
    fun the_clock_starts_at_the_first_analysed_frame_not_at_the_screen() {
        val a = AdaptiveQrSize()
        assertSame(small, a.onFrame(500_000))
        assertSame(small, a.onFrame(502_999))
        assertSame(large, a.onFrame(503_000))
    }

    @Test
    fun a_new_scan_starts_small_again() {
        val a = AdaptiveQrSize()
        a.onFrame(0); a.onFrame(5000)
        assertEquals(large, a.size)
        assertSame(small, AdaptiveQrSize().size)
    }
}
