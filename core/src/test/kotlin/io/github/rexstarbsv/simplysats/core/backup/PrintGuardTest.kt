// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrintGuardTest {
    @Test
    fun aPrintDialogOutlivesThePickerCapButNotItsOwn() {
        val t = longArrayOf(0L)
        val g = PrintGuard { t[0] }
        g.begin(secret = true)
        t[0] = PickerGuard.MAX_MS + 1
        assertTrue(g.holding())
        t[0] = PrintGuard.MAX_MS - 1
        assertTrue(g.holding())
        t[0] = PrintGuard.MAX_MS
        assertTrue(!g.holding() && g.expired())
    }

    @Test
    fun aSecretPrintCutOffByTheCapLeavesTheReminderOnce() {
        val t = longArrayOf(0L)
        val g = PrintGuard { t[0] }
        g.begin(secret = true)
        t[0] = PrintGuard.MAX_MS
        g.expire()
        assertFalse(g.expired())
        assertTrue(g.takeReminder())
        assertFalse(g.takeReminder())
    }

    @Test
    fun aStandardPrintOrAFinishedOneOwesNoReminder() {
        val t = longArrayOf(0L)
        val g = PrintGuard { t[0] }
        g.begin(secret = false)
        t[0] = PrintGuard.MAX_MS
        g.expire()
        assertFalse(g.takeReminder())
        g.begin(secret = true)
        g.end()
        t[0] += PrintGuard.MAX_MS
        g.expire()
        assertFalse(g.takeReminder())
        assertEquals(false, g.holding())
    }

    @Test
    fun aJobThatEndsPastTheCapStillLocksAndKeepsTheReminder() {
        val t = longArrayOf(0L)
        val g = PrintGuard { t[0] }
        g.begin(secret = true)
        t[0] = PrintGuard.MAX_MS + 1
        g.finish()
        assertTrue(g.expired())
        g.expire()
        assertTrue(g.takeReminder())
        assertFalse(g.expired())
    }

    @Test
    fun aJobThatEndsInsideTheCapJustLetsGo() {
        val t = longArrayOf(0L)
        val g = PrintGuard { t[0] }
        g.begin(secret = true)
        t[0] = PrintGuard.MAX_MS - 1
        g.finish()
        assertFalse(g.holding())
        assertFalse(g.expired())
    }

    @Test
    fun aPrintThatThrowsLetsGoOfTheGuardAndASecondTapWhileHeldIsIgnored() {
        val g = PrintGuard { 0L }
        var failed = false
        assertFalse(g.tryStart(secret = false, onFail = { failed = true }) { error("no print service") })
        assertFalse(g.holding())
        assertTrue(failed)
        assertTrue(g.tryStart(secret = false) { true })
        assertTrue(g.holding())
        var second = false
        assertFalse(g.tryStart(secret = false) { second = true; true })
        assertFalse(second)
        assertTrue(g.holding())
        assertFalse(g.tryStart(secret = true) { false })
    }
}
