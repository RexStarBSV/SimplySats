// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.vm.ImportState
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepState
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The screen goes off (a wipe) while a lookup, a scan or a send is still running. What the work finds after that must not
 * land on the wiped screen, and a key must not be left held by it, nor zeroed under a signer still using it.
 */
class WipeDuringWorkTest {
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    private val opened = mutableListOf<SweepSession>()
    private val closed = mutableListOf<SweepSession>()

    private fun hooked(s: SweepRig, onScan: () -> Unit = {}, onBroadcast: () -> Unit = {}): SweepNetwork {
        val real = s.net
        return object : SweepNetwork by real {
            override fun open(): SweepSession {
                val inner = real.open()
                return object : SweepSession by inner {
                    init { opened.add(this) }
                    override fun close() { closed.add(this); inner.close() }
                    override fun scanKeys(pubKeys: List<ByteArray>): ScanOutcome = inner.scanKeys(pubKeys).also { onScan() }
                    override fun scanAccount(xpub: String, gap: Int, known: Pair<Long, Long>): ScanOutcome =
                        inner.scanAccount(xpub, gap, known).also { onScan() }
                    override fun broadcast(raw: ByteArray, txid: String): BroadcastOutcome {
                        onBroadcast()
                        return inner.broadcast(raw, txid)
                    }
                }
            }
        }
    }

    @Test
    fun `a wipe during the lookup zeroes the key and the lookup puts nothing back`() = rig { s ->
        val key = s.key(41)
        s.pay(s.script(s.pubs(key, true)[0]), 30_000L)
        lateinit var vm: SweepViewModel
        var held: ByteArray? = null
        s.services.sweepNet = hooked(s, onScan = { held = vm.keyBytes; vm.wipe() })
        vm = s.sweepVm()
        vm.setKey(s.wif(key, true))
        vm.lookup()
        assertEquals(SweepState(), vm.state)
        assertNull(vm.keyBytes)
        assertNotNull(held)
        assertTrue(held!!.all { it == 0.toByte() }, "the key found before the wipe is zeroed")
    }

    @Test
    fun `a wipe during the send waits for the signer, then lets the key go, and the screen stays wiped`() = rig { s ->
        val key = s.key(42)
        s.pay(s.script(s.pubs(key, true)[0]), 30_000L)
        lateinit var vm: SweepViewModel
        var held: ByteArray? = null
        var whileSending = false
        s.services.sweepNet = hooked(s, onBroadcast = {
            held = vm.keyBytes
            vm.wipe()
            whileSending = held?.any { it != 0.toByte() } == true
        })
        vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        vm.confirm()
        assertTrue(whileSending, "the key is not zeroed under a send still running")
        assertNotNull(s.sent(), "the signed sweep still went out whole")
        assertEquals(SweepState(), vm.state, "the result does not land on the wiped screen")
        assertNull(vm.keyBytes)
        assertTrue(held!!.all { it == 0.toByte() }, "and the key is zeroed once the send returned")
    }

    @Test
    fun `a wipe during an import scan leaves no keys held and the scan puts nothing back`() = rig { s ->
        lateinit var vm: ImportViewModel
        s.services.sweepNet = hooked(s, onScan = { vm.wipe() })
        vm = s.importVm()
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals(ImportState(), vm.state)
        assertFalse(vm.keysHeld)
    }

    /** The services with a ledger that counts the refreshes asked of it; set the sweep network first. */
    private fun counting(s: SweepRig, n: java.util.concurrent.atomic.AtomicInteger): io.github.rexstarbsv.simplysats.core.data.Services {
        val real = s.services.ledger
        return s.services.withLedger(object : io.github.rexstarbsv.simplysats.core.data.LedgerView by real {
            override fun refresh(walletId: String) { n.incrementAndGet(); real.refresh(walletId) }
        })
    }

    @Test
    fun `a sweep broadcast while the screen went off still refreshes the wallet's ledger`() = rig { s ->
        val key = s.key(43)
        s.pay(s.script(s.pubs(key, true)[0]), 30_000L)
        val refreshed = java.util.concurrent.atomic.AtomicInteger()
        lateinit var vm: SweepViewModel
        s.services.sweepNet = hooked(s, onBroadcast = { vm.wipe() })
        vm = SweepViewModel(counting(s, refreshed))
        vm.setKey(s.wif(key, true)); vm.lookup()
        vm.confirm()
        assertNotNull(s.sent())
        assertEquals(SweepState(), vm.state)
        assertEquals(1, refreshed.get(), "the coins that went to the wallet are looked for")
    }

    @Test
    fun `a lookup started after the wipe keeps its key when the old send returns`() = rig { s ->
        val key = s.key(44); val later = s.key(45)
        s.pay(s.script(s.pubs(key, true)[0]), 30_000L)
        s.pay(s.script(s.pubs(later, true)[0]), 20_000L)
        lateinit var vm: SweepViewModel
        s.services.sweepNet = hooked(s, onBroadcast = {
            vm.wipe()
            Thread { vm.setKey(s.wif(later, true)); vm.lookup() }.also { it.start(); it.join() }
        })
        vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        vm.confirm()
        val kept = vm.keyBytes
        assertNotNull(kept, "the newer lookup's key is still held")
        assertTrue(kept!!.any { it != 0.toByte() }, "and was not zeroed by the old send's release")
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.SweepPhase.REVIEW, vm.state.phase)
    }

    @Test
    fun `an import sent while the screen went off refreshes the ledger and keeps the next scan's keys`() = rig { s ->
        val refreshed = java.util.concurrent.atomic.AtomicInteger()
        lateinit var vm: ImportViewModel
        s.services.sweepNet = hooked(s, onBroadcast = { vm.wipe() })
        vm = ImportViewModel(counting(s, refreshed))
        val acct = io.github.rexstarbsv.simplysats.core.ImportKeys.branches(io.github.rexstarbsv.simplysats.core.ImportKeys.parse(words, "", "") as io.github.rexstarbsv.simplysats.core.ImportKeys.Recovery.Words)
        val node = acct.first().node.child(0).child(0)
        s.pay(s.script(node.pubKey), 40_000L)
        vm.setBox(words); vm.read(); vm.scan()
        assertTrue(vm.canSweep)
        vm.confirm()
        assertNotNull(s.sent())
        assertEquals(ImportState(), vm.state)
        assertEquals(1, refreshed.get())
    }

    @Test
    fun `an import scan stops asking after a wipe`() = rig { s ->
        lateinit var vm: ImportViewModel
        var scans = 0
        s.services.sweepNet = hooked(s, onScan = { scans++; vm.wipe() })
        vm = s.importVm()
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals(1, scans, "the branches after the first are not looked up")
    }

    @Test
    fun `two wipes during a send still zero the key and close the session once it returns`() = rig { s ->
        val key = s.key(46)
        s.pay(s.script(s.pubs(key, true)[0]), 30_000L)
        lateinit var vm: SweepViewModel
        var held: ByteArray? = null
        s.services.sweepNet = hooked(s, onBroadcast = { held = vm.keyBytes; vm.wipe(); vm.wipe() })
        vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        vm.confirm()
        assertNotNull(s.sent())
        assertTrue(held!!.all { it == 0.toByte() }, "the key is zeroed by the first wipe's release")
        assertTrue(opened.isNotEmpty() && opened.all { o -> closed.any { it === o } }, "every session is closed")
    }

    @Test
    fun `two wipes during an import send still close the session once it returns`() = rig { s ->
        lateinit var vm: ImportViewModel
        s.services.sweepNet = hooked(s, onBroadcast = { vm.wipe(); vm.wipe() })
        vm = s.importVm()
        val acct = io.github.rexstarbsv.simplysats.core.ImportKeys.branches(io.github.rexstarbsv.simplysats.core.ImportKeys.parse(words, "", "") as io.github.rexstarbsv.simplysats.core.ImportKeys.Recovery.Words)
        s.pay(s.script(acct.first().node.child(0).child(0).pubKey), 40_000L)
        vm.setBox(words); vm.read(); vm.scan()
        vm.confirm()
        assertNotNull(s.sent())
        assertFalse(vm.keysHeld)
        assertTrue(opened.isNotEmpty() && opened.all { o -> closed.any { it === o } }, "every session is closed")
    }
}
