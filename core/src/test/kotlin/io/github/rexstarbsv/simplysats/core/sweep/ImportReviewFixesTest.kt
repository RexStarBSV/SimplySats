// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.ElectrumWords
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.ImportKeys.PathKind
import io.github.rexstarbsv.simplysats.core.SeedOrigin
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The review findings of the Electrum import, and the scan of the three common paths. */
class ImportReviewFixesTest {
    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    private val oldWords = "powerful random nobody notice nothing important anyway look away hidden message over"
    private val both = "tobacco dance soap grab slim carpet quarter remove love swap blouse pond"
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun ImportViewModel.scanned(box: String, path: String = ""): ImportViewModel {
        setBox(box); setPath(path); read(); scan()
        return this
    }

    private fun scriptOf(account: Bip32, chain: Long, index: Long) = TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)

    private fun stdScript(phrase: String, chain: Long, index: Long) = TxBuilder.p2pkhScript(ElectrumWords.standardRoot(phrase, "").child(chain).child(index).pubKey)

    private fun oldScript(w: ElectrumWords.OldWallet, chain: Int, index: Int) = TxBuilder.p2pkhScript(w.publicKey(chain, index))

    @Test
    fun `old Electrum words are scanned deeper without losing what was found, and coins past 30 are reached`() = rig { s ->
        val w = ElectrumWords.OldWallet.fromHexSeed(ElectrumWords.oldSeedHex(oldWords)!!)
        // 5 is inside the first window and brings 35 into reach (30 past the last used); 80 and change 70 need the larger gaps
        s.payAll(oldScript(w, 0, 5) to 10_000L, oldScript(w, 0, 35) to 20_000L, oldScript(w, 0, 80) to 40_000L, oldScript(w, 1, 70) to 80_000L)
        val vm = s.importVm().scanned(oldWords)
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertTrue(vm.state.branches.all { it.read }, "no branch is lost")
        assertNull(vm.state.error)
        assertEquals(30_000L, vm.state.provenSats, "5 and then 35, 30 past the last used")
        assertTrue(vm.state.canScanDeeper)
        vm.scanDeeper()
        assertEquals(60, vm.state.gap)
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertTrue(vm.state.branches.all { it.read }, "a gap of 60 is read, not refused")
        assertEquals(70_000L, vm.state.provenSats, "nothing held earlier is lost at gap 60, and 80 is 60 past the used 35 on the receive chain")
        vm.scanDeeper()
        assertEquals(100, vm.state.gap)
        assertTrue(vm.state.branches.all { it.read })
        assertEquals(150_000L, vm.state.provenSats)
        assertEquals(150_000L, vm.state.branches.single { it.path == PathKind.ELECTRUM_OLD }.foundSats)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(4, s.sentAll().size)
    }

    @Test
    fun `old words with only deep coins are found by the larger gaps`() = rig { s ->
        val w = ElectrumWords.OldWallet.fromHexSeed(ElectrumWords.oldSeedHex(oldWords)!!)
        s.pay(oldScript(w, 0, 90), 55_000L)
        val vm = s.importVm().scanned(oldWords)
        assertEquals(0L, vm.state.provenSats)
        vm.scanDeeper()
        assertEquals(0L, vm.state.provenSats)
        vm.scanDeeper()
        assertEquals(55_000L, vm.state.provenSats)
    }

    @Test
    fun `coins under the reading that was not picked are counted as left, and the old words are not retired`() = rig { s ->
        val bip39 = ImportKeys.account(ImportKeys.parse(both), true)
        s.payAll(scriptOf(bip39, 0, 1) to 70_000L, stdScript(both, 0, 2) to 45_000L)
        val vm = s.importVm().scanned(both)
        assertEquals(2, vm.state.choices.size)
        vm.pick(ImportKeys.Group.ELECTRUM)
        assertEquals(70_000L, vm.state.otherReadingSats)
        assertEquals(70_000L, vm.state.leftSats)
        assertTrue(vm.state.anythingLeft)
        vm.confirm()
        val st = vm.state
        assertEquals(ImportPhase.DONE, st.phase)
        assertEquals(70_000L, st.leftSats)
        assertTrue(st.anythingLeft)
        assertFalse(st.showNextStep, "never retire the words while coins remain under the other reading")
        assertEquals(2, st.readings.size)
    }

    @Test
    fun `one reading swept, the other empty, leaves nothing and the next step shows`() = rig { s ->
        s.pay(stdScript(both, 1, 0), 28_000L)
        val vm = s.importVm().scanned(both)
        assertEquals(ImportKeys.Group.ELECTRUM, vm.state.picked)
        assertEquals(0L, vm.state.leftSats)
        vm.confirm()
        assertTrue(vm.state.showNextStep)
    }

    @Test
    fun `a scan deeper that turns one reading into two clears the old review`() = rig { s ->
        val bip39 = ImportKeys.account(ImportKeys.parse(both), true)
        s.payAll(stdScript(both, 0, 2) to 45_000L, scriptOf(bip39, 0, 40) to 70_000L)
        val vm = s.importVm().scanned(both)
        assertEquals(ImportKeys.Group.ELECTRUM, vm.state.picked)
        assertTrue(vm.state.outputSats > 0 && vm.state.inputCount == 1 && vm.state.feeSats > 0)
        vm.scanDeeper()
        val st = vm.state
        assertEquals(2, st.choices.size)
        assertNull(st.picked)
        assertNull(st.review)
        assertEquals(0L, st.outputSats)
        assertEquals(0L, st.feeSats)
        assertEquals(0, st.inputCount)
        assertEquals(0L, st.sweptSats)
    }

    @Test
    fun `words with no path typed are scanned at the three common paths and each is reported`() = rig { s ->
        val a = ImportKeys.account(ImportKeys.parse("$words:m/44'/145'/0':"), true)
        val b = ImportKeys.account(ImportKeys.parse("$words:m/44'/0'/0':"), true)
        val c = ImportKeys.account(ImportKeys.parse("$words:m/44'/236'/0':"), true)
        s.payAll(scriptOf(a, 0, 1) to 10_000L, scriptOf(b, 0, 2) to 20_000L, scriptOf(c, 1, 3) to 40_000L)
        val vm = s.importVm().scanned(words)
        val st = vm.state
        assertFalse(st.pathTyped)
        assertEquals(70_000L, st.provenSats)
        fun found(path: String) = st.branches.filter { it.standard && it.pathText == path && it.path != PathKind.HANDLE }.sumOf { it.foundSats }
        assertEquals(10_000L, found("m/44'/145'/0'"))
        assertEquals(20_000L, found("m/44'/0'/0'"))
        assertEquals(40_000L, found("m/44'/236'/0'"))
        assertTrue(st.branches.all { it.read })
    }

    @Test
    fun `a typed path scans only that path`() = rig { s ->
        val a = ImportKeys.account(ImportKeys.parse("$words:m/44'/145'/0':"), true)
        val b = ImportKeys.account(ImportKeys.parse("$words:m/44'/0'/0':"), true)
        s.payAll(scriptOf(a, 0, 1) to 10_000L, scriptOf(b, 0, 2) to 20_000L)
        val vm = s.importVm().scanned(words, "m/44'/0'/0'")
        assertTrue(vm.state.pathTyped)
        assertEquals(20_000L, vm.state.provenSats)
        assertTrue(vm.state.branches.none { it.pathText == "m/44'/145'/0'" && it.path == PathKind.DEFAULT })
    }

    @Test
    fun `old Electrum phrases are recognised on the restore screen`() {
        assertEquals(SeedOrigin.ElectrumOldWords(12), SeedOrigin.detect(oldWords))
        assertEquals(SeedOrigin.ElectrumOldWords(24), SeedOrigin.detect("$oldWords $oldWords"))
        assertEquals(SeedOrigin.ElectrumOldWords(12), SeedOrigin.detect(oldWords.uppercase()))
        assertTrue(SeedOrigin.detect("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about") is SeedOrigin.Bip39English)
        assertTrue(SeedOrigin.detect(oldWords.split(" ").dropLast(1).joinToString(" ")) !is SeedOrigin.ElectrumOldWords)
    }

    @Test
    fun `an unfinished scan never offers to retire the old words`() {
        val done = io.github.rexstarbsv.simplysats.core.vm.ImportState(phase = ImportPhase.DONE, outputSats = 50_000L)
        assertTrue(done.showNextStep)
        assertFalse(done.copy(incomplete = true).showNextStep, "a branch that was not read to the end may still hold coins")
    }

    @Test
    fun `a capped Electrum scan never offers to retire the old words and still lets Scan deeper run`() {
        val done = io.github.rexstarbsv.simplysats.core.vm.ImportState(phase = ImportPhase.DONE, outputSats = 50_000L, canScanDeeper = true)
        assertFalse(done.copy(capped = true).showNextStep)
        assertTrue(done.copy(capped = true).canScanDeeper, "capped is its own flag: Scan deeper is not made to loop")
    }
}
