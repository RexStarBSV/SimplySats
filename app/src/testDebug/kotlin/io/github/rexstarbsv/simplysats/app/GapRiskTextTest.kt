// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.ui.gapRiskText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The gap-risk notice never names an address that is not shown, and never promises one that may not come. */
class GapRiskTextTest {
    @Test
    fun eachStateGetsTheTextThatIsTrueForIt() {
        assertEquals(R.string.receive_gap_risk, gapRiskText(holes = true, waiting = false))
        assertEquals(R.string.receive_gap_risk_none, gapRiskText(holes = true, waiting = true))
        assertEquals(R.string.receive_gap_risk_wait, gapRiskText(holes = false, waiting = true))
        assertEquals(R.string.receive_gap_risk_rebuilt, gapRiskText(holes = false, waiting = false))
        assertNotEquals(gapRiskText(true, true), gapRiskText(true, false))
    }
}
