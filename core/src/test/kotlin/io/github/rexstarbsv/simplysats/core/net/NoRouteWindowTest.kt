// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoRouteWindowTest {
    private val w = NoRouteWindow()

    @Test
    fun noRouteThenTheWindowRunsOutAndTheAppGoesOffline() {
        assertFalse(w.tick(true, 0))
        assertFalse(w.tick(true, NoRouteWindow.TIMEOUT_MS - 1))
        assertTrue(w.tick(true, NoRouteWindow.TIMEOUT_MS))
    }

    @Test
    fun retryInsideTheWindowStartsItAgain() {
        assertFalse(w.tick(true, 0))
        w.restart()
        assertFalse(w.tick(true, 6_000))
        assertFalse(w.tick(true, 6_000 + NoRouteWindow.TIMEOUT_MS - 1), "measured from the look after Retry")
        assertTrue(w.tick(true, 6_000 + NoRouteWindow.TIMEOUT_MS))
    }

    @Test
    fun aRouteFoundEndsTheWindowAndTheAppStaysOnline() {
        assertFalse(w.tick(true, 0))
        assertFalse(w.tick(false, 5_000))
        assertFalse(w.tick(true, 6_000), "a later gap starts a fresh window")
        assertFalse(w.tick(true, 6_000 + NoRouteWindow.TIMEOUT_MS - 1))
    }

    @Test
    fun theWindowIsLongerThanTheFirstNotice() {
        assertTrue(NoRouteWindow.TIMEOUT_MS > NoRouteWindow.NOTICE_MS)
        assertTrue(NoRouteWindow.TIMEOUT_MS == 2 * NoRouteWindow.NOTICE_MS)
    }
}
