// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The fail-closed seed-presence question.
 *
 * The property under test is asymmetric on purpose: answering "there is a seed" when there is not
 * costs the user a confusing first-run, while answering "there is no seed" when there IS one lets
 * `createSeed()` write over the only copy of a recovery phrase. Every ambiguous case must therefore
 * resolve to PRESENT.
 */
class SeedPresenceTest {

    private val TOR = listOf("state", "arti-state", "cache", "keystore")

    // ── the genuinely blank device: the ONLY case that may proceed to first-run ──

    @Test
    fun `an empty directory is absent`() {
        assertEquals(SeedPresence.Verdict.ABSENT, SeedPresence.classify(emptyList(), null))
    }

    @Test
    fun `a directory with only tor and cache files is absent`() {
        assertEquals(SeedPresence.Verdict.ABSENT, SeedPresence.classify(TOR, null))
        assertFalse(SeedPresence.seedIsPresent(TOR, null))
    }

    @Test
    fun `accounts and settings files do not look like a seed`() {
        val names = TOR + listOf("accounts.json", "backends.json", "theme.json")
        assertEquals(SeedPresence.Verdict.ABSENT, SeedPresence.classify(names, null))
    }

    // ── the normal device ──

    @Test
    fun `the primary file present and usable is readable`() {
        val names = TOR + listOf(SeedPresence.PRIMARY)
        assertEquals(SeedPresence.Verdict.READABLE, SeedPresence.classify(names, true))
        assertTrue(SeedPresence.seedIsPresent(names, true))
    }

    // ── every ambiguous case must fail CLOSED ──

    @Test
    fun `a corrupt primary is present, not absent`() {
        val names = TOR + listOf(SeedPresence.PRIMARY)
        assertEquals(SeedPresence.Verdict.PRESENT_BUT_UNREADABLE,
            SeedPresence.classify(names, false))
        assertTrue(SeedPresence.seedIsPresent(names, false),
            "a corrupt seed file must never read as a blank device")
    }

    @Test
    fun `a seed file renamed by a future build is present`() {
        // The hazard this whole class exists for: a newer build renames the file, an older build
        // must not conclude the device is blank and offer to create a seed.
        for (future in listOf("seed_state_v2.json", "seed.json", "seed_v2.json", "seedstate.json")) {
            val names = TOR + listOf(future)
            assertEquals(SeedPresence.Verdict.PRESENT_BUT_UNREADABLE,
                SeedPresence.classify(names, null), "renamed to $future")
            assertTrue(SeedPresence.seedIsPresent(names, null), "renamed to $future")
        }
    }

    @Test
    fun `contradictory input fails closed`() {
        // The names say the primary is there; the caller says it is not present at all. Rather than
        // pick one, refuse to call the device blank.
        val names = listOf(SeedPresence.PRIMARY)
        assertEquals(SeedPresence.Verdict.PRESENT_BUT_UNREADABLE,
            SeedPresence.classify(names, null))
    }

    // ── the temp file is deliberately NOT a seed ──

    @Test
    fun `a stranded temp file is not counted as a seed`() {
        // persist() writes seed_state.json.tmp then renames. If a crash strands the temp file,
        // counting it would make hasSeed() true with no primary, which routes the app into a step
        // that then throws for want of the seed it was told existed.
        val names = TOR + listOf(SeedPresence.PRIMARY + SeedPresence.TEMP_SUFFIX)
        assertEquals(SeedPresence.Verdict.ABSENT, SeedPresence.classify(names, null))
        assertFalse(SeedPresence.looksLikeSeedFile("seed_state.json.tmp"))
    }

    // ── the matcher stays narrow: the data dir is shared with Tor ──

    @Test
    fun `the matcher requires both a seed prefix and a json suffix`() {
        assertTrue(SeedPresence.looksLikeSeedFile("seed_state.json"))
        assertTrue(SeedPresence.looksLikeSeedFile("seed_anything.json"))
        assertFalse(SeedPresence.looksLikeSeedFile("seed_state.txt"))
        assertFalse(SeedPresence.looksLikeSeedFile("state.json"))
        assertFalse(SeedPresence.looksLikeSeedFile("accounts.json"))
        assertFalse(SeedPresence.looksLikeSeedFile("myseed.json"))
        assertFalse(SeedPresence.looksLikeSeedFile(""))
    }

    @Test
    fun `candidates are sorted and exclude everything else`() {
        val names = listOf("state", "seed_b.json", "accounts.json", "seed_a.json", "seed.json.tmp")
        assertEquals(listOf("seed_a.json", "seed_b.json"), SeedPresence.candidates(names))
    }
}
