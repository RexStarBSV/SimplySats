// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** No receive address while the restore check of a wallet has not completed; it returns when one completes; a failed check keeps waiting, with the state said. */
class ReceiveScanHoldTest {
    @Test
    fun `a wallet with no pending check gives its address and no scan wait`() = SweepRig().use { s ->
        assertNotNull(s.hub.receiveAddress(s.walletId))
        assertFalse(s.hub.gap(s.walletId).scanWait)
    }

    @Test
    fun `a pending restore check withholds the address and says scan wait, not the sweep wait`() = SweepRig().use { s ->
        s.wallet.deferRestore()
        assertNull(s.hub.receiveAddress(s.walletId))
        val g = s.hub.gap(s.walletId)
        assertTrue(g.scanWait)
        assertFalse(g.waiting, "it is not the sweep hold")
    }

    @Test
    fun `the address returns as soon as the check completes`() = SweepRig().use { s ->
        s.wallet.deferRestore()
        assertNull(s.hub.receiveAddress(s.walletId))
        s.wallet.refresh()
        assertFalse(s.wallet.snapshot().restorePending)
        assertNotNull(s.hub.receiveAddress(s.walletId))
        assertFalse(s.hub.gap(s.walletId).scanWait)
    }

    @Test
    fun `a check that fails keeps the wait and a later one that completes ends it`() = SweepRig().use { s ->
        s.wallet.deferRestore()
        s.r.rig.lie = { m, _, _ -> if (m == ChainRig.HISTORY) Reply.Disconnect else null }
        s.wallet.refresh()
        assertTrue(s.wallet.snapshot().restorePending)
        assertNull(s.hub.receiveAddress(s.walletId), "a failed check does not show an address")
        assertTrue(s.hub.gap(s.walletId).scanWait, "Home says so and offers Check again")
        s.r.rig.lie = { _, _, _ -> null }
        s.wallet.refresh()
        assertNotNull(s.hub.receiveAddress(s.walletId))
        Unit
    }

    @Test
    fun `a check that fails in its proof pass after both chains were read stays held until Check again, which lets it run`() = SweepRig().use { s ->
        s.r.pay(0, 0, 10_000, mine = true)
        s.wallet.deferRestore()
        s.r.rig.lie = { m, _, _ -> if (m == ChainRig.MERKLE || m == ChainRig.TX) Reply.Disconnect else null }
        s.wallet.refresh()
        assertTrue(s.wallet.snapshot().restorePending)
        assertNull(s.hub.receiveAddress(s.walletId))
        s.r.rig.lie = { _, _, _ -> null }
        s.wallet.refresh()
        assertTrue(s.wallet.snapshot().restorePending, "an unattended pass does not ask both operators about every address again")
        s.hub.checkAgain(s.walletId)
        s.wallet.refresh()
        assertFalse(s.wallet.snapshot().restorePending)
        assertNotNull(s.hub.receiveAddress(s.walletId))
        Unit
    }

    @Test
    fun `while held no batch is peeked or reserved, New address does not move the cursor, and the receive list stops short of the withheld address`() = SweepRig().use { s ->
        val before = s.wallet.snapshot().state.cursor
        s.wallet.deferRestore()
        assertNull(s.hub.peekReceive(s.walletId, 1))
        assertNull(s.hub.peekReceive(s.walletId, 3))
        assertNull(s.hub.nextAddress(s.walletId))
        assertTrue(s.wallet.snapshot().state.cursor == before, "the cursor did not move")
        val withheld = s.wallet.snapshot().receive.index
        assertTrue(s.hub.list(s.walletId, io.github.rexstarbsv.simplysats.core.model.Chain.RECEIVE).none { it.index >= withheld })
        s.wallet.refresh()
        assertNotNull(s.hub.peekReceive(s.walletId, 1))
        Unit
    }

    @Test
    fun `a held wallet reports scan wait in its gap status, which the own-wallet picker and the sweep review read`() = SweepRig().use { s ->
        s.wallet.deferRestore()
        assertTrue(s.hub.gap(s.walletId).scanWait)
        assertNull(s.hub.receiveAddress(s.walletId))
    }

    @Test
    fun `the outstanding list never contains the withheld address while held`() = SweepRig().use { s ->
        val withheld = s.wallet.snapshot().receive.index
        assertTrue(s.hub.outstanding(s.walletId).any { it.index.toLong() == withheld }, "shown when nothing is held")
        s.wallet.deferRestore()
        assertTrue(s.hub.outstanding(s.walletId).none { it.index.toLong() >= withheld })
        s.wallet.refresh()
        assertTrue(s.hub.outstanding(s.walletId).any { it.index.toLong() == withheld })
    }
}
