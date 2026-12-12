// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.data.Prepared
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Freeze coins at the one spend chokepoint: a frozen coin is never offered to a spend, and a freeze that cannot be read
 * fails CLOSED (no plan at all), never read as "nothing is frozen".
 */
class FrozenSpendTest {

    @Test
    fun `a frozen coin is left out of the spend, and freezing every coin leaves nothing to send`() {
        SendFlowRig().use { r ->
            r.fund(0, 20_000)
            r.fund(3, 10_000)
            assertEquals(30_000L, r.ledger.snapshot().proven)
            assertTrue(r.spender.maxSendable("w1") > 20_000L, "both coins are spendable before any freeze")

            // Freeze the 20,000 coin: it leaves the spend, so at most the 10,000 coin remains.
            val big = r.ledger.snapshot().state.coins.first { it.sats == 20_000L }
            r.frozenStore.save("w1", listOf(BackupFrozenCoin(big.txid, big.vout)))
            val after = r.spender.maxSendable("w1")
            assertTrue(after in 1..10_000L, "the frozen 20,000 coin is gone; only the 10,000 coin is left")

            // Freeze every coin: nothing is spendable and no plan can be made.
            r.frozenStore.save("w1", r.ledger.snapshot().state.coins.map { BackupFrozenCoin(it.txid, it.vout) })
            assertEquals(0L, r.spender.maxSendable("w1"))
            assertIs<Prepared.Insufficient>(r.prepare(null))
        }
    }

    @Test
    fun `a frozen record that cannot be read fails closed, so no spend is planned`() {
        SendFlowRig().use { r ->
            r.fund(0, 20_000)
            assertTrue(r.spender.maxSendable("w1") > 0L)
            // The record is unreadable: a spend must refuse, never read it as "nothing frozen" and offer the coin.
            r.frozenUnreadable = true
            assertEquals(0L, r.spender.maxSendable("w1"))
            assertIs<Prepared.HistoryUnavailable>(r.prepare(1_000))
        }
    }
}
