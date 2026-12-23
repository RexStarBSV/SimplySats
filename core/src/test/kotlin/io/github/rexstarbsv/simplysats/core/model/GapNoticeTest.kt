// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** Several gap notices can be true at once; the screen shows exactly one, the most urgent. */
class GapNoticeTest {
    private fun gap(warn: Boolean = false, used: Boolean = false, holes: Int = 0, risk: Boolean = false, waiting: Boolean = false) =
        GapStatus(unusedOut = 16, remaining = 4, limit = 20, warn = warn, mayHaveBeenUsed = used, holes = holes, gapRisk = risk, waiting = waiting)

    @Test
    fun nothingTrueShowsNothing() = assertEquals(GapNotice.NONE, gap().primaryNotice())

    @Test
    fun everyNoticeTrueAtOnceShowsOnlyTheMostUrgent() {
        assertEquals(GapNotice.MAY_BE_USED, gap(warn = true, used = true, holes = 2, risk = true, waiting = true).primaryNotice())
        assertEquals(GapNotice.RESTORE_RISK, gap(warn = true, holes = 2, risk = true, waiting = true).primaryNotice())
        assertEquals(GapNotice.HOLES, gap(warn = true, holes = 2, waiting = true).primaryNotice())
        assertEquals(GapNotice.NEARING_LIMIT, gap(warn = true, waiting = true).primaryNotice())
        assertEquals(GapNotice.WAITING, gap(waiting = true).primaryNotice())
    }
}
