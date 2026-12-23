// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class QrFitWithinTest {
    @Test
    fun theCodeNeverOutgrowsTheRoomOrTheFullSide() {
        assertEquals(280f, QrFit.within(280f, 500f))
        assertEquals(150f, QrFit.within(280f, 150f), "a squeezed screen gets a smaller code than the 40 percent floor")
        assertEquals(QrFit.MIN_SIDE, QrFit.within(280f, -20f))
    }
}
