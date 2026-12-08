// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.ImportKeys.PathKind
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The scan fixes on the sweep and import side: a custom path's handle key, a lost answer then no route, a deep import. */
class ScanFixesSweepTest {
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    @Test
    fun `N4 a custom path also scans its own handle key under both derivations`() = rig { s ->
        val box = "$words:m/44'/145'/5':"
        val rec = ImportKeys.parse(box)
        val branches = ImportKeys.branches(rec)
        for (standard in listOf(true, false)) {
            val expected = ImportKeys.account(rec, standard).child(2).child(0).pubKey
            assertTrue(branches.any { it.path == PathKind.HANDLE && it.standard == standard && it.node.pubKey.contentEquals(expected) }, "standard=$standard")
        }
        val custom = ImportKeys.account(rec, true)
        s.pay(TxBuilder.p2pkhScript(custom.child(2).child(0).pubKey), 9_000L)
        val vm = s.importVm()
        vm.setBox(box); vm.setPath(""); vm.setPassphrase(""); vm.read(); vm.scan()
        assertEquals(9_000L, vm.state.provenSats)
        assertEquals(9_000L, vm.state.branches.single { it.path == PathKind.HANDLE && it.foundSats > 0 }.foundSats)
    }

    @Test
    fun `N6 a lost answer followed by no route is sent not yet seen, and sending again uses the same signed bytes`() = rig { s ->
        val key = s.key(21)
        s.pay(s.script(s.pubs(key, true)[0]), 60_000)
        var blocked = false
        val transport = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
                if (blocked) throw Transport.EgressBlocked("no route")
                return s.r.rig.net.open(endpoint, circuit)
            }
        }
        s.services.sweepNet = LedgerSweepNetwork(Chain.REGTEST, s.r.service, { secret, version -> s.r.rig.engineOver(transport, secret, version) }, { s.r.now })
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        assertEquals(SweepPhase.REVIEW, vm.state.phase)
        s.r.rig.lie = { m, _, _ -> if (m == "blockchain.transaction.broadcast") { blocked = true; Reply.Disconnect } else null }
        vm.confirm()
        assertEquals(SweepPhase.UNSEEN, vm.state.phase)
        assertNull(vm.state.error)
        val txid = assertNotNull(vm.state.txid)
        blocked = false
        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        assertEquals(txid, vm.state.txid)
        assertTrue(s.r.rig.knownTxs().any { it.txidHex() == txid })
    }

    @Test
    fun `S2 a sweep whose operators answer the histories and then go quiet on the proofs is incomplete, not mined and not proven here`() = rig { s ->
        val key = s.key(22)
        s.pay(s.script(s.pubs(key, true)[0]), 60_000)
        val transport = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
                val inner = s.r.rig.net.open(endpoint, circuit)
                return object : ElectrumConnection by inner {
                    override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                        if (!String(request).contains("get_merkle")) return inner.exchange(request, timeoutMs, maxResponseBytes)
                        s.r.rig.clock.ms += 100_000
                        throw java.net.SocketTimeoutException("no answer")
                    }
                }
            }
        }
        s.services.sweepNet = LedgerSweepNetwork(Chain.REGTEST, s.r.service, { secret, version -> s.r.rig.engineOver(transport, secret, version) }, { s.r.now })
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.SweepError.INCOMPLETE, vm.state.error)
        assertTrue(vm.state.phase != SweepPhase.REVIEW)
    }

    private class Scripted(val script: (String, Int, Pair<Long, Long>) -> ScanOutcome) : SweepSession {
        override val chain: Chain = Chain.REGTEST
        override fun scanKeys(pubKeys: List<ByteArray>): ScanOutcome = ScanOutcome.Done(emptyList(), 3, 3)
        override fun scanAccount(xpub: String, gap: Int, known: Pair<Long, Long>): ScanOutcome = script(xpub, gap, known)
        override fun broadcast(raw: ByteArray, txid: String): BroadcastOutcome = BroadcastOutcome.Accepted
        override fun seen(txid: String): Boolean = false
    }

    @Test
    fun `N7 an import that stops short lists and sweeps the proven coins it found and scan deeper goes on from its depth`() = rig { s ->
        val stdX = ImportKeys.account(ImportKeys.parse(words), true).xpub()
        val coin = WatchOnlyScan.Coin("ab".repeat(32), 0, 25_000L, 0, 3, 100, WatchOnlyScan.State.CONFIRMED, "-")
        val calls = ArrayList<Pair<String, Pair<Long, Long>>>()
        var round = 0
        val session = Scripted { xpub, _, known ->
            calls += xpub to known
            when {
                xpub == stdX && round == 0 -> ScanOutcome.Unavailable(Notice.INCOMPLETE, 40L to 2L, listOf(coin))
                xpub == stdX -> ScanOutcome.Done(emptyList(), 3, 3, known)
                else -> ScanOutcome.Done(emptyList(), 3, 3, 7L to -1L)
            }
        }
        s.services.sweepNet = object : SweepNetwork {
            override val chain: Chain = Chain.REGTEST
            override fun open(): SweepSession = session
        }
        val vm = s.importVm()
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertTrue(vm.state.incomplete, "the scan says it is not finished")
        assertEquals(25_000L, vm.state.provenSats)
        assertTrue(vm.canSweep)
        val std = vm.state.branches.first { it.path == PathKind.DEFAULT && it.standard }
        assertFalse(std.read)
        assertEquals(25_000L, std.foundSats)
        assertTrue(calls.filter { it.first == stdX }.all { it.second == (-1L to -1L) })
        assertTrue(vm.state.canScanDeeper)
        round = 1
        vm.scanDeeper()
        assertEquals(40L to 2L, calls.last { it.first == stdX }.second, "the first branch goes on from where it stopped")
        assertEquals(7L to -1L, calls.last { it.first != stdX }.second, "so does every other key set")
        assertFalse(vm.state.incomplete)
        // a fresh scan starts from nothing again
        vm.read(); vm.scan()
        assertEquals(-1L to -1L, calls.last { it.first == stdX }.second)
    }
}
