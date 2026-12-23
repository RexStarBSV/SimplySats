// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.ElectrumWords
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.ImportKeys.PathKind
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Electrum and ElectrumSV words through the same import: scanned over the fake operators, swept with Keep apart, signed and sent. */
class ElectrumImportSweepTest {
    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    private val standard = "future demand grief flush borrow ceiling tattoo curious chuckle crowd leg bundle"
    private val oldWords = "powerful random nobody notice nothing important anyway look away hidden message over"
    private val both = "tobacco dance soap grab slim carpet quarter remove love swap blouse pond"

    private fun ImportViewModel.scanned(box: String, pass: String = ""): ImportViewModel {
        setBox(box); setPassphrase(pass); read(); scan()
        return this
    }

    private fun stdScript(words: String, pass: String, chain: Long, index: Long) =
        TxBuilder.p2pkhScript(ElectrumWords.standardRoot(words, pass).child(chain).child(index).pubKey)

    @Test
    fun `new style Electrum words are found at receive and change, and swept apart by default`() = rig { s ->
        s.payAll(stdScript(standard, "", 0, 0) to 40_000L, stdScript(standard, "", 0, 7) to 25_000L, stdScript(standard, "", 1, 2) to 30_000L)
        val vm = s.importVm()
        vm.setBox(standard); vm.read()
        assertEquals(ImportPhase.CONFIRM, vm.state.phase)
        assertEquals(setOf(ImportKeys.Group.ELECTRUM), vm.state.readings)
        vm.scan()
        val st = vm.state
        assertEquals(ImportPhase.RESULT, st.phase)
        assertEquals(95_000L, st.provenSats)
        assertEquals(SweepBuilder.Mode.KEEP_APART, st.mode)
        assertEquals(95_000L, st.branches.single { it.path == PathKind.ELECTRUM }.foundSats)
        assertTrue(st.choices.isEmpty())
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(3, s.sentAll().size, "one transaction for each old address")
        assertFalse(vm.keysHeld)
    }

    @Test
    fun `the seed extension decides which wallet is read`() = rig { s ->
        s.pay(stdScript(standard, "Seed Extension 1", 0, 3), 50_000L)
        val without = s.importVm().scanned(standard)
        assertEquals(0L, without.state.provenSats)
        val with = s.importVm().scanned(standard, "Seed Extension 1")
        assertEquals(50_000L, with.state.provenSats)
        assertTrue(with.state.hasPassphrase)
    }

    @Test
    fun `old Electrum words are found at uncompressed addresses and swept`() = rig { s ->
        val w = ElectrumWords.OldWallet.fromHexSeed(ElectrumWords.oldSeedHex(oldWords)!!)
        s.payAll(TxBuilder.p2pkhScript(w.publicKey(0, 0)) to 60_000L, TxBuilder.p2pkhScript(w.publicKey(1, 1)) to 20_000L,
            TxBuilder.p2pkhScript(w.publicKey(0, 12)) to 15_000L)
        val vm = s.importVm()
        vm.setBox(oldWords); vm.read()
        assertEquals(setOf(ImportKeys.Group.ELECTRUM_OLD), vm.state.readings)
        vm.scan()
        assertEquals(95_000L, vm.state.provenSats)
        assertEquals(95_000L, vm.state.branches.single { it.path == PathKind.ELECTRUM_OLD }.foundSats)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        val txs = s.sentAll()
        assertEquals(3, txs.size)
        // each input is signed for an uncompressed key: a 65 byte public key ends the unlocking script
        assertTrue(txs.all { tx -> tx.inputs.all { it.script.size > 65 && it.script[it.script.size - 66] == 65.toByte() && it.script[it.script.size - 65] == 4.toByte() } })
    }

    @Test
    fun `old words typed as hex are swept the same way`() = rig { s ->
        val w = ElectrumWords.OldWallet.fromHexSeed("acb740e454c3134901d7c8f16497cc1c")
        s.pay(TxBuilder.p2pkhScript(w.publicKey(0, 4)), 33_000L)
        val vm = s.importVm().scanned("acb740e454c3134901d7c8f16497cc1c")
        assertEquals(33_000L, vm.state.provenSats)
    }

    @Test
    fun `a phrase that is both reads both ways, shows what each holds, and sweeps only the one picked`() = rig { s ->
        val bip39 = ImportKeys.account(ImportKeys.parse(both), true)
        s.payAll(TxBuilder.p2pkhScript(bip39.child(0).child(1).pubKey) to 70_000L, stdScript(both, "", 0, 2) to 45_000L)
        val vm = s.importVm()
        vm.setBox(both); vm.read()
        assertEquals(setOf(ImportKeys.Group.BIP39, ImportKeys.Group.ELECTRUM), vm.state.readings)
        vm.scan()
        var st = vm.state
        assertEquals(ImportPhase.RESULT, st.phase)
        assertEquals(mapOf(ImportKeys.Group.BIP39 to 70_000L, ImportKeys.Group.ELECTRUM to 45_000L), st.choices.associate { it.group to it.sats })
        assertNull(st.picked)
        assertNull(st.review, "nothing is reviewed until the user picks")
        assertFalse(vm.canSweep && st.outputSats > 0)
        vm.pick(ImportKeys.Group.ELECTRUM)
        st = vm.state
        assertEquals(ImportKeys.Group.ELECTRUM, st.picked)
        assertEquals(45_000L, st.provenSats)
        assertTrue(st.outputSats > 0)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        val tx = s.sent()!!
        assertEquals(1, tx.inputs.size)
        assertEquals(45_000L - vm.state.feeSats, tx.outputs.single().value)
    }

    @Test
    fun `only one reading holding coins is swept without a choice`() = rig { s ->
        s.pay(stdScript(both, "", 1, 0), 28_000L)
        val vm = s.importVm().scanned(both)
        assertTrue(vm.state.choices.isEmpty())
        assertEquals(ImportKeys.Group.ELECTRUM, vm.state.picked)
        assertEquals(2, vm.state.readings.size, "both readings are shown on the review, as Sweeping: Electrum")
        assertEquals(28_000L, vm.state.provenSats)
    }

    @Test
    fun `refused kinds never reach a scan`() = rig { s ->
        val vm = s.importVm()
        vm.setBox("oil digital lazy scheme ritual lady repair shell worth annual flip napkin"); vm.read()
        assertEquals(ImportKeys.Why.ELECTRUM_SEGWIT, vm.state.refused)
        assertEquals(ImportPhase.INPUT, vm.state.phase)
        vm.setBox("symbol victory mirror road virus tooth before ecology carry ankle jazz river"); vm.read()
        assertEquals(ImportKeys.Why.ELECTRUM_TWO_FACTOR, vm.state.refused)
    }
}
