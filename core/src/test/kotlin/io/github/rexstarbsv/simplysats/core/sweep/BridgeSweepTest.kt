// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy
import io.github.rexstarbsv.simplysats.core.bridge.BroadcastExtra
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A sweep goes to the user's relay bridge as well as to the operators, never instead, and the bridge cannot change its outcome. */
class BridgeSweepTest {

    private fun run(extra: () -> BroadcastExtra?, seen: MutableList<BridgeBroadcast>, check: (SweepRig, SweepPhase) -> Unit) {
        SweepRig().use { s ->
            s.services.sweepNet = LedgerSweepNetwork(s.chain, s.r.service, s.r.engine(), { s.r.now }, extra = extra, onBridge = { seen += it })
            val key = s.key(21)
            s.pay(s.script(s.pubs(key, true)[0]), 60_000)
            val vm = s.sweepVm()
            vm.setKey(s.wif(key, true)); vm.lookup(); vm.confirm()
            check(s, vm.state.phase)
        }
    }

    @Test
    fun `the swept transaction is handed to the bridge and to the operators`() {
        val got = ArrayList<Pair<String, String>>()
        val seen = ArrayList<BridgeBroadcast>()
        run({ BroadcastExtra { raw, id -> got += raw to id; BridgeBroadcast.Accepted(2) } }, seen) { s, phase ->
            assertEquals(SweepPhase.DONE, phase)
            val tx = assertNotNull(s.sent(), "the operators were sent it")
            assertEquals(listOf(s.hex(tx) to tx.txidHex()), got)
            assertEquals(listOf<BridgeBroadcast>(BridgeBroadcast.Accepted(2)), seen)
        }
    }

    @Test
    fun `a bridge that fails, charges or throws changes nothing about the sweep`() {
        for (answer in listOf<() -> BridgeBroadcast?>(
            { BridgeBroadcast.Failed(BridgeWhy.TIMEOUT) }, { BridgeBroadcast.Charges }, { null }, { throw IllegalStateException("boom") },
        )) {
            val seen = ArrayList<BridgeBroadcast>()
            run({ BroadcastExtra { _, _ -> answer() } }, seen) { s, phase ->
                assertEquals(SweepPhase.DONE, phase)
                assertNotNull(s.sent())
                assertTrue(seen.size <= 1)
            }
        }
    }

    @Test
    fun `with no bridge set the sweep is as before`() {
        val seen = ArrayList<BridgeBroadcast>()
        run({ null }, seen) { s, phase ->
            assertEquals(SweepPhase.DONE, phase)
            assertNotNull(s.sent())
            assertTrue(seen.isEmpty())
        }
    }

    @Test
    fun `a bridge that took it after no operator could be reached makes it sent, not yet seen, never no route`() = SweepRig().use { s ->
        var blocked = false
        val transport = object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport {
            override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, circuit: io.github.rexstarbsv.simplysats.core.electrum.Circuit) =
                if (blocked) throw io.github.rexstarbsv.simplysats.core.Transport.EgressBlocked("no route") else s.r.rig.net.open(endpoint, circuit)
        }
        s.services.sweepNet = LedgerSweepNetwork(s.chain, s.r.service, { secret, version -> s.r.rig.engineOver(transport, secret, version) }, { s.r.now },
            extra = { BroadcastExtra { _, _ -> BridgeBroadcast.Accepted(2) } })
        val key = s.key(21)
        s.pay(s.script(s.pubs(key, true)[0]), 60_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        blocked = true
        vm.confirm()
        assertEquals(SweepPhase.UNSEEN, vm.state.phase)
        assertNotNull(vm.state.txid)
        Unit
    }
}
