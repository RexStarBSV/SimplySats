// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.vm.OwnWallets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Sending to another wallet of this app.
 *
 * The point of the picker is that the address never goes through the clipboard, where
 * clipboard-replacement malware swaps it for one of its own and nobody checks thirty-four characters.
 * What is testable without a node is the part that decides WHICH wallet, and whether the on-chain
 * linking warning is owed; the money path itself is covered unstubbed in RegtestOwnWalletTest.
 */
class OwnWalletsTest {

    @Test
    fun `a pair key is the same whichever way round the transfer goes`() {
        // The warning is about the LINK, and a link has no direction: having warned about A to B, the
        // app must not warn again, and must not think B to A is a different thing.
        assertEquals(OwnWallets.pairKey("a", "b"), OwnWallets.pairKey("b", "a"))
        assertEquals(OwnWallets.pairKey("w2", "w10"), OwnWallets.pairKey("w10", "w2"))
    }

    @Test
    fun `different pairs are different keys`() {
        assertTrue(OwnWallets.pairKey("a", "b") != OwnWallets.pairKey("a", "c"))
        assertTrue(OwnWallets.pairKey("a", "b") != OwnWallets.pairKey("c", "d"))
    }

    @Test
    fun `the warning is owed for a pair not seen, and not for one already seen`() {
        val seen = setOf(OwnWallets.pairKey("a", "b"))
        assertFalse(OwnWallets.linkWarningNeeded(seen, "a", "b"), "already warned about this link")
        assertFalse(OwnWallets.linkWarningNeeded(seen, "b", "a"), "the other direction is the same link")
        assertTrue(OwnWallets.linkWarningNeeded(seen, "a", "c"), "a different link is owed its own warning")
        assertTrue(OwnWallets.linkWarningNeeded(emptySet(), "a", "b"), "nothing seen yet")
    }

    @Test
    fun `a wallet this phone cannot spend from is marked as such`() {
        // Sending to a level 2 or watch-only wallet is allowed on purpose: receiving needs only the
        // xpub, and moving coins to paper is what somebody wants this for. What must not happen is
        // doing it without being told the phone can no longer spend them.
        fun d(level: io.github.rexstarbsv.simplysats.core.model.ColdLevel, watch: Boolean) =
            OwnWallets.Destination(
                id = "w", name = "W", level = level, watchOnly = watch,
                seal = io.github.rexstarbsv.simplysats.core.model.Seal("wallet", "ab67134ac0ed"),
                address = "1A", provenSats = 0, ageMillis = null, neverScanned = true,
            )
        assertTrue(d(io.github.rexstarbsv.simplysats.core.model.ColdLevel.TWO, false).cannotSpendHere, "level 2 is paper only")
        assertTrue(d(io.github.rexstarbsv.simplysats.core.model.ColdLevel.ONE, true).cannotSpendHere, "watch-only holds no key")
        assertFalse(d(io.github.rexstarbsv.simplysats.core.model.ColdLevel.ONE, false).cannotSpendHere, "a level 1 wallet can spend")
    }
}
