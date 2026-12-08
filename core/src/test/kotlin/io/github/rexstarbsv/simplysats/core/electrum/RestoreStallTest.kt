// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A restore whose network goes quiet halfway ends in a bounded time, incomplete, and blames nobody. */
class RestoreStallTest {
    /** The network as a phone in a tunnel sees it: after [answers] requests nothing is answered, and every open hangs for [openMs] before it fails. */
    private class Tunnel(val clock: FakeClock, val inner: ElectrumTransport, var answers: Int, val openMs: Long) : ElectrumTransport {
        var quietAt = -1L
        override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
            if (answers <= 0) { quietAt = quietAt.takeIf { it >= 0 } ?: clock.ms; clock.ms += openMs; throw java.net.SocketTimeoutException("open timed out") }
            val c = inner.open(endpoint, circuit)
            return object : ElectrumConnection {
                override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                    if (answers-- <= 0) { quietAt = quietAt.takeIf { it >= 0 } ?: clock.ms; clock.ms += timeoutMs; throw java.net.SocketTimeoutException("timed out") }
                    return c.exchange(request, timeoutMs, maxResponseBytes)
                }
                override fun close() = c.close()
            }
        }
    }

    @Test
    fun `operators that stop answering mid-scan end the pass within the stall bound and are not blamed`() {
        val addrs = Sample.receive(400)
        val w = World()
        for (i in listOf(3, 18, 33)) w.pay(addrs[i], 1_000, 100)
        val rig = Rig(w.seal(), withChecker = false, operatorCount = 4)
        val tunnel = Tunnel(rig.clock, rig.net, 60, openMs = 60_000)
        val engine = LookupEngine(tunnel, rig.spreader, EngineConfig(), { rig.clock.ms }, { rig.clock.ms += it }, java.util.Random(12))
        val pass = engine.newPass(unbounded = true)
        val scan = RestoreScan({ a, p -> pass.lookup(a, p) }).scanChain { addrs[it] }
        val stalled = pass.stalled
        pass.close()
        assertTrue(tunnel.quietAt >= 0, "the operators went quiet")
        assertFalse(scan.complete)
        assertEquals(emptySet(), scan.flagged)
        assertEquals(emptySet(), scan.disagreeing)
        val waited = rig.clock.ms - tunnel.quietAt
        assertTrue(waited <= 180_000, "waited ${waited / 1000} s after the operators went quiet")
        assertTrue(stalled, "the pass says it ended for want of an answer")
    }
}
