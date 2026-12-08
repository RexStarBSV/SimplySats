// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.payment
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sweep asks each operator on a circuit of its own, as the wallet's broadcast does: no two operators share one. */
class SweepCircuitsTest {

    @Test
    fun `a sweep broadcast and a look for a transaction use one circuit per operator`() = SweepRig().use { s ->
        val tx = payment(9_100, listOf(byteArrayOf(0x51) to 1_000L))
        s.r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Disconnect else null }
        val session = s.net.open()
        session.broadcast(tx.serialize(), tx.txidHex())
        val sent = s.r.rig.requests.filter { it.method == ChainRig.BROADCAST }
        assertEquals(s.r.rig.operators.size, sent.size)
        assertEquals(sent.size, sent.map { it.circuit.token }.toSet().size, "two operators shared a circuit")
        session.seen(tx.txidHex())
        val looked = s.r.rig.requests.filter { it.method == ChainRig.TX }
        assertEquals(s.r.rig.operators.size, looked.size)
        assertEquals(looked.size, looked.map { it.circuit.token }.toSet().size)
        assertEquals(emptySet(), sent.map { it.circuit.token }.toSet() intersect looked.map { it.circuit.token }.toSet())
        session.close()
    }
}
