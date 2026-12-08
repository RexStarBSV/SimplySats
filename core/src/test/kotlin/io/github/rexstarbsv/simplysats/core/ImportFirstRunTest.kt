// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Import from SimplyCash" on the first-run screen: one path, a new wallet first, then the import screen. */
class ImportFirstRunTest {
    private fun setup(): SetupViewModel {
        val rig = VaultRig()
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        return SetupViewModel(services)
    }

    @Test
    fun theImportEntryMakesANewWalletAndRemembersToOpenTheImport() {
        val vm = setup()
        assertFalse(vm.state.thenImport)
        vm.chooseImport()
        assertEquals(SetupStep.NEW_OPTIONS, vm.state.step)
        assertTrue(vm.state.thenImport)
    }

    @Test
    fun stepBackToTheChoiceOrAbandoningDropsTheImportIntent() {
        val vm = setup()
        vm.chooseImport()
        assertTrue(vm.back())
        assertEquals(SetupStep.CHOOSE, vm.state.step)
        assertFalse(vm.state.thenImport)
        vm.chooseImport()
        vm.abandon()
        assertFalse(vm.state.thenImport)
        assertEquals(SetupStep.CHOOSE, vm.state.step)
    }

    @Test
    fun theOtherChoicesNeverOpenTheImport() {
        val vm = setup()
        vm.chooseNew()
        assertFalse(vm.state.thenImport)
    }
}
