// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.ledger.PendingSpend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A broadcast never starts without a hold behind it. */
class HandOverMissingTest {
    @Test
    fun `a signed payment whose reservation was let go is refused, and nothing is sent`() {
        SendFlowRig(account = Keygen.account(PHRASE_12, ""), level = ColdLevel.TWO).use { r ->
            r.fund(0, 1_000_000)
            assertIs<PaperSignResult.Signed>(r.spender.sign("w1", r.ready(200_000), PHRASE_12.toCharArray(), CharArray(0)))
            r.lr.now += PendingSpend.MAX_AGE_MS + 1
            r.ledger.refresh()
            assertTrue(r.ledger.pending().isEmpty(), "the age rule did not let go of the unsent reservation")
            r.radios.set(wifi = true)
            assertIs<SendResult.Refused>(r.spender.broadcast("w1"))
            assertTrue(r.sentTxs.isEmpty(), "the bytes left the phone with no hold behind them")
            assertTrue(r.ledger.pending().isEmpty())
        }
    }

    @Test
    fun `handOver says false for a reservation that is not there, and saves nothing`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            assertEquals<Any?>(false, r.ledger.handOver("0000000000000000"))
            assertTrue(r.ledger.pending().isEmpty())
        }
    }
}
