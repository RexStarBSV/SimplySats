// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.vm.ImportState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The review warns when the fee is a tenth of what is sent or more. */
class FeeShareReviewTest {
    @Test
    fun `a 600 satoshi payment from a 1241 satoshi coin exposes the warning`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_241)
            val quote = r.ready(600)
            assertEquals(641L, quote.fee)
            assertEquals(106L, quote.feeSharePercent)
        }
    }

    @Test
    fun `an ordinary payment shows no warning`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            assertNull(r.ready(100_000).feeSharePercent)
        }
    }

    @Test
    fun `the import review warns at a tenth of what is swept, and not under 546 satoshis`() {
        assertEquals(10L, ImportState(provenSats = 10_000, feeSats = 1_000).feeSharePercent)
        assertNull(ImportState(provenSats = 10_000, feeSats = 999).feeSharePercent)
        assertNull(ImportState(provenSats = 500, feeSats = 400).feeSharePercent)
    }
}
