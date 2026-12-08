// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The version stamp the phone writes, and its reader: a file from the future is refused rather
 * than opened and half-understood.
 */
class StoredFormatTest {

    @Test
    fun `the current version is usable`() {
        assertEquals(StoredFormat.Verdict.USABLE,
            StoredFormat.classify(StoredFormat.CURRENT_VERSION))
        assertTrue(StoredFormat.isUsable(StoredFormat.CURRENT_VERSION))
        assertNull(StoredFormat.explain(StoredFormat.CURRENT_VERSION),
            "there is nothing to tell the user about a file this build understands")
    }

    @Test
    fun `a newer version is refused, not opened`() {
        for (future in listOf(2, 3, 99)) {
            assertEquals(StoredFormat.Verdict.FROM_THE_FUTURE, StoredFormat.classify(future))
            assertFalse(StoredFormat.isUsable(future))
        }
    }

    @Test
    fun `an absent stamp fails closed`() {
        // Every file this app has written carries the stamp, so its absence means a file this app
        // did not write. That is unreadable, not "probably fine".
        assertEquals(StoredFormat.Verdict.UNREADABLE, StoredFormat.classify(null))
        assertFalse(StoredFormat.isUsable(null))
    }

    @Test
    fun `a zero or negative stamp is malformed, not old`() {
        assertEquals(StoredFormat.Verdict.UNREADABLE, StoredFormat.classify(0))
        assertEquals(StoredFormat.Verdict.UNREADABLE, StoredFormat.classify(-1))
    }

    @Test
    fun `the future message names both versions and the one remedy that works`() {
        val message = StoredFormat.explain(7)
        assertNotNull(message)
        assertTrue(message.contains("7"), "the file's version must be named")
        assertTrue(message.contains("${StoredFormat.CURRENT_VERSION}"))
        assertTrue(message.contains("Update"), "it must point at the remedy")
        assertTrue(message.contains("recovery phrase"), "the backstop must be stated")
        // The phone has no read-only mode and no export. Do not imply otherwise.
        assertFalse(message.contains("read-only"))
        assertFalse(message.contains("export"))
    }

    @Test
    fun `the unreadable message does not blame the user or promise a rescue`() {
        val message = StoredFormat.explain(null)
        assertNotNull(message)
        assertTrue(message.contains("Nothing has been changed"))
        assertTrue(message.contains("recovery phrase"))
    }

    @Test
    fun `a future stamp and a corrupt file resolve to the same seed verdict`() {
        // Both mean "something is here this build does not understand", and the only decision that
        // hangs on it is "may we write over this". The answer is no in both cases.
        val names = listOf(SeedPresence.PRIMARY)
        val fromFuture = SeedPresence.classify(names, StoredFormat.isUsable(2))
        val corrupt = SeedPresence.classify(names, StoredFormat.isUsable(null))
        assertEquals(SeedPresence.Verdict.PRESENT_BUT_UNREADABLE, fromFuture)
        assertEquals(fromFuture, corrupt)
    }
}
