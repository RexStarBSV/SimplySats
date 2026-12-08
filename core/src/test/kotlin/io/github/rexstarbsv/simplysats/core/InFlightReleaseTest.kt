// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.PendingSpend
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Release pressed while a payment is going out cannot drop its hold. */
class InFlightReleaseTest {
    @Test
    fun `Release during the broadcast keeps the hold, and the answer still lands on it`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            val first = AtomicBoolean(true)
            val released = AtomicInteger(-1)
            val during = AtomicReference<List<PendingSpend>>(emptyList())
            r.rig.lie = { m, _, _ ->
                if (m == ChainRig.BROADCAST && first.compareAndSet(true, false)) {
                    released.set(r.ledger.releaseMayHaveGoneOut())
                    during.set(r.ledger.pending())
                }
                null
            }
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
            assertEquals(0, released.get(), "Release freed a payment that was still going out")
            assertEquals(1, during.get().size)
            val after = r.ledger.pending().single()
            assertTrue(after.handedOver && !after.mayHaveGoneOut, "the answer found no hold to land on")
        }
    }

    @Test
    fun `Release after the broadcast ended in a lost answer still frees the hold`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "txn-already-known") else null }
            assertIs<SendResult.MayHaveGoneOut>(r.spender.send("w1", quote, PIN, ""))
            assertEquals(1, r.ledger.releaseMayHaveGoneOut())
            assertTrue(r.ledger.pending().isEmpty())
        }
    }

    @Test
    fun `the status does not offer Release for a payment that is only going out`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            val hub = LedgerHub({ listOf(r.info) }, { r.lr.xpub }, InkanSealProvider(), r.lr.store) { _, _ -> r.ledger }
            val first = AtomicBoolean(true)
            val during = AtomicReference<LedgerStatus?>(null)
            r.rig.lie = { m, _, _ ->
                if (m == ChainRig.BROADCAST && first.compareAndSet(true, false)) during.set(hub.status("w1"))
                null
            }
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
            val s = assertNotNull(during.get())
            assertEquals(0, s.mayHaveGoneOut, "Home would show may-have-gone-out for a payment still going out")
            assertEquals(1, s.sentNotSeen)
        }
    }
}
