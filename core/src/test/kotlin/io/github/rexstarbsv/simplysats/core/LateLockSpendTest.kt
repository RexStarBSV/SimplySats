// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SpendCheck
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LateLockSpendTest {

    /** A lock that lands after the account was opened and the payment signed: nothing was sent, so nothing stays held or shows as sent. */
    @Test fun a_lock_after_signing_frees_the_coins_and_shows_nothing_as_sent() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val before = r.ledger.snapshot()
            var reads = 0
            val spender = WalletSpender(
                { r.info }, { r.ledger }, { r.lr.xpub }, r.accounts, { tx, coins -> r.sentTxs += tx; r.broadcaster.send(tx, coins) },
                r.seals, r.addressVersion, r.secrets, SpendCheck { e, c, h -> SecondOperatorCheck.run(e, c, allowOne = false, held = h) }, { r.lr.now },
                sessionLocked = { ++reads > 1 },
            )
            val quote = assertIs<io.github.rexstarbsv.simplysats.core.data.Prepared.Ready>(spender.prepare("w1", r.outside, 100_000)).quote
            assertIs<SendResult.Stale>(spender.send("w1", quote, PIN, ""))
            assertTrue(reads >= 2, "the lock was read after signing")
            assertTrue(r.ledger.pending().isEmpty(), "no reservation is left holding the coins")
            assertTrue(r.sentTxs.isEmpty(), "nothing was broadcast")
            assertEquals(before.state.coins.size, r.ledger.snapshot().state.coins.size)
            assertEquals(before.proven, r.ledger.snapshot().proven, "the balance is whole")
        }
    }
}
