// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.ClipboardClaim
import io.github.rexstarbsv.simplysats.core.model.ClipboardClaim.Action
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A copied receiving address comes off the clipboard again, and nothing else ever does. The class sees
 * only the random marker the app puts in its clip's description, never the clipboard's content.
 *
 * The times are the monotonic clock the app passes in (SystemClock.elapsedRealtime); a wall clock never
 * enters the class, which is what makes "a changed clock cannot extend it" a property of the type.
 */
class ClipboardClaimTest {
    private val addr = "marker-7f3a91c2"
    private val after = ClipboardClaim.CLEAR_AFTER_MS

    @Test
    fun nothingCopiedMeansNothingToDo() {
        val c = ClipboardClaim()
        assertEquals(Action.NONE, c.check(0L, addr))
        assertFalse(c.holding)
    }

    @Test
    fun ourClipWaitsUntilItsTimeThenIsCleared() {
        val c = ClipboardClaim()
        c.copied(addr, 1_000L)
        assertTrue(c.holding)
        assertEquals(Action.WAIT, c.check(1_000L, addr))
        assertEquals(Action.WAIT, c.check(1_000L + after - 1, addr))
        assertEquals(Action.CLEAR, c.check(1_000L + after, addr))
        c.cleared()
        assertFalse(c.holding)
        assertEquals(Action.NONE, c.check(1_000L + after + 1, addr))
    }

    @Test
    fun somethingElseOnTheClipboardIsNeverClearedAndEndsTheClaim() {
        val c = ClipboardClaim()
        c.copied(addr, 0L)
        assertEquals(Action.NONE, c.check(after, ""), "a clip with no marker of ours: someone else's")
        assertFalse(c.holding, "a clip that is not ours ends the claim, so it is never retried against")
        // Even if our address came back later by some other route, the claim is gone: we do not clear it.
        assertEquals(Action.NONE, c.check(after + 10, addr))
    }

    @Test
    fun anUnreadableClipboardKeepsTheClaimForTheNextFocus() {
        // Android 10+ returns null to an app without focus. That is not "not ours": it is "cannot see".
        val c = ClipboardClaim()
        c.copied(addr, 0L)
        assertEquals(Action.RETRY, c.check(after + 5, null))
        assertTrue(c.holding)
        assertEquals(Action.CLEAR, c.check(after + 60_000, addr))
    }

    @Test
    fun aFailedClearKeepsTheClaim() {
        val c = ClipboardClaim()
        c.copied(addr, 0L)
        assertEquals(Action.CLEAR, c.check(after, addr))
        // the caller could not clear (refused); it does not call cleared()
        assertTrue(c.holding)
        assertEquals(Action.CLEAR, c.check(after + 1, addr))
    }

    @Test
    fun aNewerCopyRestartsTheClockAndReplacesTheText() {
        val c = ClipboardClaim()
        c.copied(addr, 0L)
        val second = "marker-0b55e6d4"
        c.copied(second, 60_000L)
        assertEquals(Action.WAIT, c.check(after, second), "the first copy's deadline no longer applies")
        assertEquals(Action.NONE, c.check(60_000L + after, addr), "the first address is not ours any more")
    }

    @Test
    fun theClipboardIsNotTouchedUntilAClaimIsDue() {
        val c = ClipboardClaim()
        assertFalse(c.due(10_000_000L), "no claim: never look")
        c.copied(addr, 0L)
        assertFalse(c.due(after - 1))
        assertTrue(c.due(after))
        c.cleared()
        assertFalse(c.due(after + 1))
    }

    @Test
    fun anotherAppsMarkerIsNotOurs() {
        val c = ClipboardClaim()
        c.copied(addr, 0L)
        assertEquals(Action.NONE, c.check(after, "marker-0000000"))
        assertFalse(c.holding)
    }

    @Test
    fun theWaitIsAboutTwoMinutesAsTheScreenSays() {
        // The screen says "about two minutes". Keep the number and the words together.
        assertEquals(120_000L, ClipboardClaim.CLEAR_AFTER_MS)
    }

    @Test
    fun `a claim left by an earlier process is adopted with the time already gone`() {
        val c = ClipboardClaim(clearAfterMs = 120_000)
        c.adopt("m", ageMs = 100_000, nowMs = 5_000)
        assertFalse(c.due(5_000 + 19_999))
        assertTrue(c.due(5_000 + 20_000))
        assertEquals(ClipboardClaim.Action.CLEAR, c.check(25_000, "m"))
        assertEquals(ClipboardClaim.Action.NONE, ClipboardClaim().also { it.adopt("m", 0, 0) }.check(200_000, "other"))
    }

    @Test
    fun `an adopted claim whose clock went back waits the full time, and an old one is due at once`() {
        val back = ClipboardClaim(clearAfterMs = 120_000)
        back.adopt("m", ageMs = -50_000, nowMs = 1_000)
        assertFalse(back.due(1_000 + 119_999))
        assertTrue(back.due(1_000 + 120_000))
        val old = ClipboardClaim(clearAfterMs = 120_000)
        old.adopt("m", ageMs = 9_000_000, nowMs = 1_000)
        assertTrue(old.due(1_000))
    }
}
